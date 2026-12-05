/*
 * Prehistorik 2 on the TV: the platform side of the rewrite of the game's engine ("blues" by
 * Gregory Montoir, in twojstaryzdomu's maintained version made for larger screens; fetched at
 * build time, see CMakeLists.txt). The engine runs on a thread of its own and calls the functions
 * below (struct sys_t) for the picture, the sound and the keys:
 *
 *  - the picture is put together here, in software, as that version's SDL2 code draws it (the
 *    screen, the sprites over it with their colour key, the code screen's wave, the game-over
 *    slide, fades, transitions) and handed over one frame at a time; the screen (Pre2Activity)
 *    scales it up on the GPU;
 *  - the sound is mixed by the engine when the screen's sound thread asks for more;
 *  - the keys come from the screen as presses and releases, taken when the game looks for them,
 *    so a key held down does not press again what the game has already let go of;
 *  - the engine's fatal errors (a file missing) end the game, not the app (print_error here).
 *
 * Nothing here knows about Android but the log and the JNI functions at the end, so the same file
 * also builds on a PC for testing (PRE2_HOST).
 */

#include <errno.h>
#include <pthread.h>
#include <setjmp.h>
#include <stdarg.h>
#include <time.h>
#include <unistd.h>
#include "sys.h"
#include "message.h"
#include "sys_sine.h"
#include "util.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "OtthonPre2", __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "OtthonPre2", __VA_ARGS__)
#else
#define LOGI(...) do { fprintf(stdout, __VA_ARGS__); fputc('\n', stdout); } while (0)
#define LOGW(...) do { fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } while (0)
#endif

#include "pre2_android.h"

struct options_t g_options;
struct message_t g_message = {
	.add = add,
	.get = get,
	.clear = clear,
	.clear_all = clear_all
};
extern struct game_t game;

#define MAX_SPRITES 512
#define MAX_SHEETS 3
#define COPPER_BARS_H 80
static const int FADE_STEPS = 16;

/* ---------- the picture ---------- */

struct rect_t {
	int x, y, w, h;
};

struct sheet_t {
	int count;
	struct sys_rect_t *r;
	uint8_t *data;
	int w, h;
	int key;
	bool update_pal;
	uint32_t pal[256];
};

struct sprite_t {
	int sheet, num, x, y;
	bool xflip, centred;
};

static uint32_t _screen_pal[256];   /* the screen's colours */
static uint8_t _sheet_rgb[256 * 3]; /* the sprites' colours (SDL's palette) */
static uint32_t *_screen;           /* the screen, in colour (SDL's texture) */
static uint32_t *_out;              /* a frame being put together */
static struct sheet_t _sheets[MAX_SHEETS];
static struct sprite_t _sprites[MAX_SPRITES];
static int _sprites_count;
static struct rect_t _sprites_clip;
static int _shake_dx, _shake_dy;
static int _centred_x, _centred_y;
static int _copper_key = -1;
static uint32_t _copper_pal[COPPER_BARS_H];
static const struct rect_t *_clip; /* what is drawn now is clipped to this (SDL's clip rect) */

/* the slide (game over: the picture comes up from the bottom) */
static struct {
	struct rect_t *b, *br, *c, *f;
	int *pos;
	int end, last_pos, step;
} _slide;

/* the code screen's wave */
static int16_t _sine_index;
static int _sine_direction;
static int8_t _sine_offset_y;
static uint16_t _sine_scale_x, _sine_scale_y;

/* the frame for the screen, and the state the screen asks about */
static pthread_mutex_t _frame_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t _frame_cond = PTHREAD_COND_INITIALIZER;
static uint32_t *_front;
static int _front_w, _front_h;
static uint32_t _front_seq, _taken_seq;
static volatile int _ended;
static char _error[256];

/* keys, pause, quit */
#define QUEUE_SIZE 64
static pthread_mutex_t _input_lock = PTHREAD_MUTEX_INITIALIZER;
static struct { int key; int down; } _keys[QUEUE_SIZE];
static int _keys_head, _keys_tail;
static volatile int _quit;
static volatile int _paused;

/* bytes in memory R, G, B, A: what the screen uploads as RGBA */
static inline uint32_t rgba(int r, int g, int b) {
	return 0xFF000000u | ((uint32_t)b << 16) | ((uint32_t)g << 8) | (uint32_t)r;
}

static void present() {
	pthread_mutex_lock(&_frame_lock);
	if (_front && g_sys.w == _front_w && g_sys.h == _front_h) {
		memcpy(_front, _out, (size_t)_front_w * _front_h * sizeof(uint32_t));
		++_front_seq;
		pthread_cond_broadcast(&_frame_cond);
	}
	pthread_mutex_unlock(&_frame_lock);
}

static void fill_black(uint32_t *p, int n) {
	const uint32_t black = rgba(0, 0, 0);
	for (int i = 0; i < n; ++i) {
		p[i] = black;
	}
}

/* SDL_RenderCopy without scaling: [s] of the screen to [d] of the frame (null: all of it),
   within the clip rect */
static void copy_rect(const struct rect_t *s, const struct rect_t *d) {
	struct rect_t src = s ? *s : (struct rect_t){ 0, 0, g_sys.w, g_sys.h };
	struct rect_t dst = d ? *d : (struct rect_t){ 0, 0, g_sys.w, g_sys.h };
	const int w = MIN(src.w, dst.w);
	const int h = MIN(src.h, dst.h);
	if (w <= 0 || h <= 0) {
		return;
	}
	int cx0 = 0, cy0 = 0, cx1 = g_sys.w, cy1 = g_sys.h;
	if (_clip) {
		cx0 = MAX(cx0, _clip->x);
		cy0 = MAX(cy0, _clip->y);
		cx1 = MIN(cx1, _clip->x + _clip->w);
		cy1 = MIN(cy1, _clip->y + _clip->h);
	}
	for (int j = 0; j < h; ++j) {
		const int sy = src.y + j, dy = dst.y + j;
		if (sy < 0 || sy >= g_sys.h || dy < cy0 || dy >= cy1) {
			continue;
		}
		for (int i = 0; i < w; ++i) {
			const int sx = src.x + i, dx = dst.x + i;
			if (sx < 0 || sx >= g_sys.w || dx < cx0 || dx >= cx1) {
				continue;
			}
			_out[dy * g_sys.w + dx] = _screen[sy * g_sys.w + sx];
		}
	}
}

/* ---------- time ---------- */

/* time without the pauses: a pause does not count towards the level's clock */
static uint64_t _start_ms, _paused_ms;

static uint64_t now_ms() {
	struct timespec ts;
	clock_gettime(CLOCK_MONOTONIC, &ts);
	return (uint64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static void sleep_ms(int ms) {
	if (ms <= 0) {
		return;
	}
	struct timespec ts = { ms / 1000, (long)(ms % 1000) * 1000000L };
	while (nanosleep(&ts, &ts) == -1 && errno == EINTR) {
	}
}

/* ---------- keys ---------- */

static void apply_key(int key, int down, struct input_t *in) {
	uint8_t bit = 0;
	switch (key) {
	case PRE2_KEY_LEFT:  bit = INPUT_DIRECTION_LEFT; break;
	case PRE2_KEY_RIGHT: bit = INPUT_DIRECTION_RIGHT; break;
	case PRE2_KEY_UP:    bit = INPUT_DIRECTION_UP; break;
	case PRE2_KEY_JUMP:  bit = INPUT_DIRECTION_UP; break;
	case PRE2_KEY_DOWN:  bit = INPUT_DIRECTION_DOWN; break;
	case PRE2_KEY_SPACE: in->space = down; break;
	case PRE2_KEY_1:     in->digit1 = down; break;
	case PRE2_KEY_2:     in->digit2 = down; break;
	case PRE2_KEY_3:     in->digit3 = down; break;
	default:
		/* a hex digit ('0'-'9', 'a'-'f') for the code screen */
		if (key >= PRE2_KEY_HEX && key < PRE2_KEY_HEX + 128 && down && in->raw) {
			in->hex = (uint8_t)(key - PRE2_KEY_HEX);
		}
		break;
	}
	if (bit) {
		if (down) {
			in->direction |= bit;
		} else {
			in->direction &= ~bit;
		}
	}
}

static void drain_keys() {
	pthread_mutex_lock(&_input_lock);
	while (_keys_tail != _keys_head) {
		apply_key(_keys[_keys_tail].key, _keys[_keys_tail].down, &g_sys.input);
		_keys_tail = (_keys_tail + 1) % QUEUE_SIZE;
	}
	pthread_mutex_unlock(&_input_lock);
}

/* ---------- sound ---------- */

static pthread_mutex_t _audio_lock = PTHREAD_MUTEX_INITIALIZER;
static sys_audio_cb _audio_cb;
static void *_audio_param;

/* ---------- the engine's errors ---------- */

static jmp_buf _exit_jmp;
static volatile int _in_game;
static pthread_t _thread;
static int _thread_started;

/* replaces util.c's (which ends the process): what went wrong is kept, the game's thread ends */
void print_error(const char *msg, ...) {
	va_list va;
	va_start(va, msg);
	vsnprintf(_error, sizeof(_error), msg, va);
	va_end(va);
	LOGW("ERROR: %s", _error);
	if (_in_game) {
		longjmp(_exit_jmp, 1);
	}
	_exit(1);
}

/* ---------- struct sys_t ---------- */

static int a_init() {
	g_sys.w = g_sys.h = 0;
	memset(_screen_pal, 0, sizeof(_screen_pal));
	memset(_sheet_rgb, 0, sizeof(_sheet_rgb));
	memset(_sheets, 0, sizeof(_sheets));
	_sprites_count = 0;
	_shake_dx = _shake_dy = 0;
	_copper_key = -1;
	_clip = 0;
	g_sys.input.raw = false;
	return 0;
}

static void a_fini() {
	for (int i = 0; i < MAX_SHEETS; ++i) {
		free(_sheets[i].r);
		free(_sheets[i].data);
	}
	memset(_sheets, 0, sizeof(_sheets));
	free(_screen);
	_screen = 0;
	free(_out);
	_out = 0;
}

static void a_set_screen_size(int w, int h, const char *caption, int scale, const char *filter, bool fullscreen, bool hybrid_color) {
	g_sys.w = MAX(w, ORIG_W);
	g_sys.h = MAX(h, ORIG_H);
	_centred_x = (g_sys.w - ORIG_W) / 2;
	_centred_y = (g_sys.h - ORIG_H) / 2;
	free(_screen);
	free(_out);
	_screen = (uint32_t *)calloc((size_t)g_sys.w * g_sys.h, sizeof(uint32_t));
	_out = (uint32_t *)calloc((size_t)g_sys.w * g_sys.h, sizeof(uint32_t));
	if (!_screen || !_out) {
		print_error("Failed to allocate screen buffer");
	}
	fill_black(_screen, g_sys.w * g_sys.h);
	_sprites_clip.x = 0;
	_sprites_clip.y = 0;
	_sprites_clip.w = g_sys.w;
	_sprites_clip.h = g_sys.h;
	_sine_index = 0;
	_sine_direction = 1;
	_sine_offset_y = ORIG_H / 2 - sine_tbl[0];
	_sine_scale_x = 2;
	_sine_scale_y = 10;
	g_sys.hybrid_color = hybrid_color;
}

static uint32_t amiga_color(uint16_t color, uint8_t *rgb) {
	uint8_t r = (color >> 8) & 15;
	r |= r << 4;
	uint8_t g = (color >> 4) & 15;
	g |= g << 4;
	uint8_t b = color & 15;
	b |= b << 4;
	if (rgb) {
		rgb[0] = r;
		rgb[1] = g;
		rgb[2] = b;
	}
	return rgba(r, g, b);
}

static void sheet_palette(struct sheet_t *s) {
	for (int i = 0; i < 256; ++i) {
		s->pal[i] = rgba(_sheet_rgb[i * 3], _sheet_rgb[i * 3 + 1], _sheet_rgb[i * 3 + 2]);
	}
}

static void a_set_screen_palette(const uint8_t *colors, int offset, int count, int depth) {
	const int shift = 8 - depth;
	for (int i = 0; i < count && offset + i < 256; ++i) {
		int r = *colors++;
		int g = *colors++;
		int b = *colors++;
		if (depth != 8) {
			r = (r << shift) | (r >> (depth - shift));
			g = (g << shift) | (g >> (depth - shift));
			b = (b << shift) | (b >> (depth - shift));
		}
		r &= 255;
		g &= 255;
		b &= 255;
		_screen_pal[offset + i] = rgba(r, g, b);
		_sheet_rgb[(offset + i) * 3] = r;
		_sheet_rgb[(offset + i) * 3 + 1] = g;
		_sheet_rgb[(offset + i) * 3 + 2] = b;
	}
	/* as SDL makes the sprites' textures again on a new palette */
	for (int i = 0; i < MAX_SHEETS; ++i) {
		if (_sheets[i].data && _sheets[i].update_pal) {
			sheet_palette(&_sheets[i]);
		}
	}
}

static void a_set_palette_amiga(const uint16_t *colors, int offset) {
	for (int i = 0; i < 16 && offset + i < 256; ++i) {
		_screen_pal[offset + i] = amiga_color(colors[i], &_sheet_rgb[(offset + i) * 3]);
	}
}

static void a_set_copper_bars(const uint16_t *data) {
	if (!data) {
		_copper_key = -1;
		return;
	}
	_copper_key = (data[0] - 0x180) / 2;
	const uint16_t *src = data + 1;
	uint32_t *dst = _copper_pal;
	for (int i = 0; i < COPPER_BARS_H / 5; ++i) {
		const int j = i + 1;
		*dst++ = amiga_color(src[j], 0);
		*dst++ = amiga_color(src[i], 0);
		*dst++ = amiga_color(src[j], 0);
		*dst++ = amiga_color(src[i], 0);
		*dst++ = amiga_color(src[j], 0);
	}
}

static void a_set_palette_color(int i, const uint8_t *colors) {
	int r = colors[0];
	r = ((r << 2) | (r >> 4)) & 255;
	int g = colors[1];
	g = ((g << 2) | (g >> 4)) & 255;
	int b = colors[2];
	b = ((b << 2) | (b >> 4)) & 255;
	_screen_pal[i & 255] = rgba(r, g, b);
}

static void draw_sprite(const struct sprite_t *spr, const struct rect_t *clip) {
	const struct sheet_t *sheet = &_sheets[spr->sheet];
	if (!sheet->data || spr->num < 0 || spr->num >= sheet->count) {
		return;
	}
	const struct sys_rect_t *r = &sheet->r[spr->num];
	int x = spr->x + _shake_dx;
	int y = spr->y + _shake_dy;
	if (_slide.br) {
		x += _slide.br->x - _centred_x;
		y += _slide.br->y - _centred_y;
	}
	if (spr->centred) {
		x += _centred_x;
		y += _centred_y;
	}
	const int cx0 = MAX(0, clip->x);
	const int cy0 = MAX(0, clip->y);
	const int cx1 = MIN(clip->x + clip->w, g_sys.w);
	const int cy1 = MIN(clip->y + clip->h, g_sys.h);
	for (int j = 0; j < r->h; ++j) {
		const int dy = y + j;
		const int sy = r->y + j;
		if (dy < cy0 || dy >= cy1 || sy < 0 || sy >= sheet->h) {
			continue;
		}
		const uint8_t *src = sheet->data + sy * sheet->w;
		uint32_t *dst = _out + dy * g_sys.w;
		for (int i = 0; i < r->w; ++i) {
			const int dx = x + i;
			if (dx < cx0 || dx >= cx1) {
				continue;
			}
			const int sx = r->x + (spr->xflip ? (r->w - 1 - i) : i);
			if (sx < 0 || sx >= sheet->w) {
				continue;
			}
			const uint8_t c = src[sx];
			if (c != sheet->key) {
				dst[dx] = sheet->pal[c];
			}
		}
	}
}

static void draw_sprites() {
	struct rect_t clip;
	if (!g_sys.centred) {
		clip = _slide.c ? *_slide.c : _sprites_clip;
	} else {
		clip = (struct rect_t){ _centred_x, _centred_y, ORIG_W, ORIG_H };
	}
	for (int i = 0; i < _sprites_count; ++i) {
		const struct sprite_t *spr = &_sprites[i];
		if (g_sys.paused && (spr->num < 241 || spr->num > 241 + 32)) {
			continue;
		}
		draw_sprite(spr, &clip);
	}
}

static struct rect_t *new_rect(int x, int y, int w, int h) {
	struct rect_t *r = (struct rect_t *)malloc(sizeof(struct rect_t));
	if (!r) {
		print_error("Failed to allocate the slide");
	}
	r->x = x;
	r->y = y;
	r->w = w;
	r->h = h;
	return r;
}

static void init_slide() {
	if (_slide.br) {
		return;
	}
	const struct sys_rect_t *s = &g_sys.slide_rect;
	struct rect_t *f = new_rect(0, s->y ? s->y : g_sys.h - s->h, g_sys.w, s->h);
	struct rect_t *b = new_rect(0, 0, ORIG_W, ORIG_H);
	struct rect_t *br = new_rect(0, 0, ORIG_W, ORIG_H);
	switch (g_sys.slide_type) {
	case SLIDE_BOTTOM:
		br->y = g_sys.h;
		_slide.end = g_sys.slide_end ? g_sys.slide_end : (b->y > _centred_y ? f->y + f->h : _centred_y);
		_slide.pos = &br->y;
		*_slide.pos = MAX(0, *_slide.pos - _slide.last_pos);
		_slide.step = -1;
		if (!g_sys.centred) {
			br->x += _centred_x;
		}
		break;
	}
	_slide.b = b;
	_slide.br = br;
	_slide.c = new_rect(_centred_x, 0, ORIG_W, f->y);
	_slide.f = f;
}

static void a_clear_slide() {
	g_sys.slide_type = 0;
	free(_slide.b);
	free(_slide.br);
	free(_slide.c);
	free(_slide.f);
	_slide.b = _slide.br = _slide.c = _slide.f = 0;
	_slide.pos = 0;
	_slide.last_pos = 0;
}

static void update_slide() {
	if (g_sys.slide_type && _slide.pos && *_slide.pos != _slide.end) {
		*_slide.pos += _slide.step;
		++_slide.last_pos;
	}
}

static void reinit_slide() {
	if (g_sys.slide_type) {
		const int type = g_sys.slide_type;
		const int last = _slide.last_pos;
		a_clear_slide();
		g_sys.slide_type = type;
		_slide.last_pos = last;
		init_slide();
	}
}

static void a_resize_screen() {
	a_set_screen_size(g_sys.w, g_sys.h, 0, 1, 0, true, g_sys.hybrid_color);
	reinit_slide();
}

static void sine_screen() {
	const int sine_x = (uint16_t)_sine_index;
	const int sine_y = ((sine_tbl[_sine_index]) + _sine_offset_y) * _sine_scale_y / 10 * _sine_scale_x;
	const int cx = _centred_x, cy = _centred_y;
	const struct rect_t s1 = { cx + MAX(0, -sine_x), cy + MAX(0, -sine_y), ORIG_W - abs(sine_x), ORIG_H - abs(sine_y) };
	const struct rect_t d1 = { cx + MAX(0, sine_x), cy + MAX(0, sine_y), s1.w, s1.h };
	const struct rect_t s2 = { sine_x > 0 ? s1.x + s1.w : cx, sine_y > 0 ? s1.y + s1.h : cy, ORIG_W - s1.w, ORIG_H - s1.h };
	const struct rect_t d2 = { cx, sine_y < 0 ? d1.h + d1.y : cy, sine_x, s2.h };
	const struct rect_t s3 = { s1.x, sine_y > 0 ? s1.y + s1.h : cy, s1.w, ORIG_H - s1.h };
	const struct rect_t d3 = { cx + MAX(0, sine_x), d2.y, d1.w, ORIG_H - d1.h };
	const struct rect_t s4 = { s1.x + s1.w, s1.y, ORIG_W - s1.w, s1.h };
	const struct rect_t d4 = { cx, cy + MAX(0, sine_y), sine_x, d1.h };
	copy_rect(&s1, &d1);
	copy_rect(&s2, &d2);
	copy_rect(&s3, &d3);
	copy_rect(&s4, &d4);
	_sine_index = (_sine_index + _sine_direction + ORIG_W) % ORIG_W;
}

static void a_update_screen_cached(const uint8_t *p, int present_now, bool cache_redraw) {
	if (!_screen || !_out) {
		return;
	}
	if (!cache_redraw && p) {
		if (_copper_key != -1) {
			for (int j = 0; j < g_sys.h; ++j) {
				if (j / 2 < COPPER_BARS_H) {
					const uint32_t line = _copper_pal[j / 2];
					for (int i = 0; i < g_sys.w; ++i) {
						_screen[j * g_sys.w + i] = (p[i] == _copper_key) ? line : _screen_pal[p[i]];
					}
				} else {
					for (int i = 0; i < g_sys.w; ++i) {
						_screen[j * g_sys.w + i] = _screen_pal[p[i]];
					}
				}
				p += g_sys.w;
			}
		} else {
			for (int i = 0; i < g_sys.w * g_sys.h; ++i) {
				_screen[i] = _screen_pal[p[i]];
			}
		}
	}
	if (present_now) {
		fill_black(_out, g_sys.w * g_sys.h);
		const struct rect_t shaken = { _shake_dx, _shake_dy, g_sys.w, g_sys.h };
		const struct rect_t *src = 0, *dst = &shaken;
		if (g_sys.slide_type) {
			init_slide();
			src = _slide.b;
			dst = _slide.br;
			_clip = _slide.c;
		}
		if (g_sys.sine) {
			sine_screen();
		} else {
			copy_rect(src, dst);
		}
		_clip = 0;
		draw_sprites();
		if (_slide.f) {
			copy_rect(_slide.f, _slide.f);
		}
		present();
		if (_slide.br) {
			update_slide();
		}
	}
}

static void a_update_screen(const uint8_t *p, int present_now) {
	a_update_screen_cached(p, present_now, false);
}

static void a_shake_screen(int dx, int dy) {
	_shake_dx = dx;
	_shake_dy = dy;
}

static void fade(int in) {
	if (!_out) {
		return;
	}
	for (int i = 0; i <= FADE_STEPS && !_quit; ++i) {
		int alpha = 255 * i / FADE_STEPS;
		if (in) {
			alpha = 255 - alpha;
		}
		fill_black(_out, g_sys.w * g_sys.h);
		copy_rect(0, 0);
		draw_sprites();
		if (_slide.f) {
			copy_rect(_slide.f, _slide.f);
		}
		const int keep = 255 - alpha;
		for (int k = 0; k < g_sys.w * g_sys.h; ++k) {
			const uint32_t c = _out[k];
			const uint32_t r = ((c & 255) * keep) / 255;
			const uint32_t g = (((c >> 8) & 255) * keep) / 255;
			const uint32_t b = (((c >> 16) & 255) * keep) / 255;
			_out[k] = 0xFF000000u | (b << 16) | (g << 8) | r;
		}
		present();
		sleep_ms(30);
	}
	_sprites_count = 0;
}

static void a_fade_in_palette() {
	if (!g_sys.input.quit) {
		fade(1);
	}
}

static void a_fade_out_palette() {
	if (!g_sys.input.quit) {
		fade(0);
	}
}

static void a_transition_screen(const struct sys_rect_t *s, enum sys_transition_e type, bool open) {
	if (!_out || !s || s->w <= 0 || s->h <= 0) {
		return;
	}
	const int step_w = MAX(1, s->w / (FADE_STEPS + 1));
	const int step_h = MAX(1, s->h / (FADE_STEPS + 1) * s->w / s->h);
	struct rect_t r = { 0, 0, 0, (type == TRANSITION_CURTAIN) ? s->h : 0 };
	int guard = 0;
	do {
		if (open) {
			r.w += step_w;
			r.x = (s->w - r.w) / 2;
		} else {
			r.w = s->w;
			r.y += step_h / 2 + step_h % 2;
			r.h -= MIN(step_h, r.h);
		}
		fill_black(_out, g_sys.w * g_sys.h);
		if (type == TRANSITION_SQUARE) {
			r.y = (s->h - r.h) / 2;
			if (r.y < 0) {
				r.y = 0;
			}
			r.h += step_h;
			if (r.y + r.h > s->h) {
				r.h = s->h - r.y;
			}
		}
		copy_rect(&r, &r);
		present();
		sleep_ms(30);
	} while (((r.x > r.x % step_w && open) || (r.y < s->h / 2 && !open)) && (type == TRANSITION_CURTAIN || r.y > r.y % step_h)
		&& !_quit && ++guard < 200);
}

static void a_process_events() {
	drain_keys();
	if (_quit) {
		g_sys.input.quit = true;
		return;
	}
	if (_paused) {
		const uint64_t from = now_ms();
		while (_paused && !_quit) {
			sleep_ms(50);
		}
		_paused_ms += now_ms() - from;
		drain_keys();
		if (_quit) {
			g_sys.input.quit = true;
		}
	}
}

static void a_sleep(int duration) {
	/* a quit is not kept waiting by the game's pauses (the credits wait seconds) */
	while (duration > 0 && !_quit) {
		const int step = duration > 50 ? 50 : duration;
		sleep_ms(step);
		duration -= step;
	}
}

static uint32_t a_get_timestamp() {
	return (uint32_t)(now_ms() - _start_ms - _paused_ms);
}

static void a_start_audio(sys_audio_cb callback, void *param) {
	pthread_mutex_lock(&_audio_lock);
	_audio_cb = callback;
	_audio_param = param;
	pthread_mutex_unlock(&_audio_lock);
}

static void a_stop_audio() {
	pthread_mutex_lock(&_audio_lock);
	_audio_cb = 0;
	_audio_param = 0;
	pthread_mutex_unlock(&_audio_lock);
}

static void a_lock_audio() {
	pthread_mutex_lock(&_audio_lock);
}

static void a_unlock_audio() {
	pthread_mutex_unlock(&_audio_lock);
}

static void a_render_load_sprites(int spr_type, int count, const struct sys_rect_t *r, const uint8_t *data, int w, int h, uint8_t color_key, bool update_pal) {
	if (spr_type < 0 || spr_type >= MAX_SHEETS) {
		return;
	}
	struct sheet_t *sheet = &_sheets[spr_type];
	free(sheet->r);
	free(sheet->data);
	memset(sheet, 0, sizeof(*sheet));
	sheet->r = (struct sys_rect_t *)malloc(count * sizeof(struct sys_rect_t));
	sheet->data = (uint8_t *)malloc((size_t)w * h);
	if (!sheet->r || !sheet->data) {
		print_error("Failed to allocate sprites");
	}
	memcpy(sheet->r, r, count * sizeof(struct sys_rect_t));
	memcpy(sheet->data, data, (size_t)w * h);
	sheet->count = count;
	sheet->w = w;
	sheet->h = h;
	sheet->key = color_key;
	sheet->update_pal = update_pal;
	sheet_palette(sheet);
}

static void a_render_unload_sprites(int spr_type) {
	if (spr_type < 0 || spr_type >= MAX_SHEETS) {
		return;
	}
	struct sheet_t *sheet = &_sheets[spr_type];
	free(sheet->r);
	free(sheet->data);
	memset(sheet, 0, sizeof(*sheet));
}

static void a_render_add_sprite(int spr_type, int frame, int x, int y, int xflip, bool centred) {
	if (_sprites_count >= MAX_SPRITES || spr_type < 0 || spr_type >= MAX_SHEETS) {
		return;
	}
	struct sprite_t *spr = &_sprites[_sprites_count++];
	spr->sheet = spr_type;
	spr->num = frame;
	spr->x = x;
	spr->y = y;
	spr->xflip = xflip != 0;
	spr->centred = centred;
}

static void a_render_clear_sprites() {
	_sprites_count = 0;
}

static void a_render_set_sprites_clipping_rect(int x, int y, int w, int h) {
	_sprites_clip.x = x;
	_sprites_clip.y = y;
	_sprites_clip.w = w;
	_sprites_clip.h = h;
}

struct sys_t g_sys = {
	.init = a_init,
	.fini = a_fini,
	.set_screen_size = a_set_screen_size,
	.set_screen_palette = a_set_screen_palette,
	.set_palette_amiga = a_set_palette_amiga,
	.set_copper_bars = a_set_copper_bars,
	.set_palette_color = a_set_palette_color,
	.fade_in_palette = a_fade_in_palette,
	.fade_out_palette = a_fade_out_palette,
	.clear_slide = a_clear_slide,
	.resize_screen = a_resize_screen,
	.update_screen = a_update_screen,
	.update_screen_cached = a_update_screen_cached,
	.shake_screen = a_shake_screen,
	.transition_screen = a_transition_screen,
	.process_events = a_process_events,
	.sleep = a_sleep,
	.get_timestamp = a_get_timestamp,
	.start_audio = a_start_audio,
	.stop_audio = a_stop_audio,
	.lock_audio = a_lock_audio,
	.unlock_audio = a_unlock_audio,
	.render_load_sprites = a_render_load_sprites,
	.render_unload_sprites = a_render_unload_sprites,
	.render_add_sprite = a_render_add_sprite,
	.render_clear_sprites = a_render_clear_sprites,
	.render_set_sprites_clipping_rect = a_render_set_sprites_clipping_rect,
};

/* ---------- the game's thread ---------- */

static char _data_path[1024];

static void *run_game(void *arg) {
	_in_game = 1;
	if (setjmp(_exit_jmp) == 0) {
		g_sys.init();
		g_sys.set_screen_size(g_options.screen_w, g_options.screen_h, game.name, 1, 0, true, g_options.hybrid_color);
		game.run(_data_path);
		g_sys.fini();
	} else {
		/* the engine gave up (print_error): what it said is in _error; the process ends with
		   the screen, so what it had is not freed here */
		a_stop_audio();
		if (!_error[0]) {
			snprintf(_error, sizeof(_error), "The game stopped");
		}
	}
	_in_game = 0;
	pthread_mutex_lock(&_frame_lock);
	_ended = 1;
	pthread_cond_broadcast(&_frame_cond);
	pthread_mutex_unlock(&_frame_lock);
	return 0;
}

int pre2_start(const char *data_path, int screen_w, int screen_h, int cheats) {
	if (_thread_started) {
		return -1;
	}
	snprintf(_data_path, sizeof(_data_path), "%s", data_path);
	/* as the original's main.c sets them */
	memset(&g_options, 0, sizeof(g_options));
	g_options.start_xpos16 = -1;
	g_options.start_ypos16 = -1;
	g_options.cheats = cheats;
	g_options.amiga_copper_bars = true;
	g_options.amiga_colors = true;
	g_options.show_map = true;
	g_options.animate_tiles = true;
	/* whole tiles, never smaller than the original */
	g_options.screen_w = MAX(ORIG_W, (screen_w + 15) & ~15);
	g_options.screen_h = MAX(ORIG_H, screen_h);
	g_sys.audio = true;
	g_sys.animate_tiles = true;
	g_sys.input.jump_button[0] = 'A';
	_error[0] = 0;
	_ended = 0;
	_quit = 0;
	_paused = 0;
	_keys_head = _keys_tail = 0;
	_start_ms = now_ms();
	_paused_ms = 0;
	_front_w = g_options.screen_w;
	_front_h = g_options.screen_h;
	_front = (uint32_t *)calloc((size_t)_front_w * _front_h, sizeof(uint32_t));
	if (!_front) {
		return -1;
	}
	_front_seq = _taken_seq = 0;
	if (pthread_create(&_thread, 0, run_game, 0) != 0) {
		return -1;
	}
	_thread_started = 1;
	return 0;
}

int pre2_width() {
	return _front_w;
}

int pre2_height() {
	return _front_h;
}

int pre2_take_frame(uint32_t *dst, int wait_ms) {
	int got = 0;
	pthread_mutex_lock(&_frame_lock);
	if (_front_seq == _taken_seq && !_ended && wait_ms > 0) {
		struct timespec ts;
		clock_gettime(CLOCK_REALTIME, &ts);
		ts.tv_sec += wait_ms / 1000;
		ts.tv_nsec += (long)(wait_ms % 1000) * 1000000L;
		if (ts.tv_nsec >= 1000000000L) {
			ts.tv_sec += 1;
			ts.tv_nsec -= 1000000000L;
		}
		pthread_cond_timedwait(&_frame_cond, &_frame_lock, &ts);
	}
	if (_front_seq != _taken_seq && _front && dst) {
		memcpy(dst, _front, (size_t)_front_w * _front_h * sizeof(uint32_t));
		_taken_seq = _front_seq;
		got = 1;
	}
	const int ended = _ended;
	pthread_mutex_unlock(&_frame_lock);
	if (got) {
		return 1;
	}
	return ended ? -1 : 0;
}

void pre2_key(int key, int down) {
	if (key == PRE2_KEY_QUIT) {
		if (down) {
			_quit = 1;
		}
		return;
	}
	pthread_mutex_lock(&_input_lock);
	const int next = (_keys_head + 1) % QUEUE_SIZE;
	if (next != _keys_tail) {
		_keys[_keys_head].key = key;
		_keys[_keys_head].down = down;
		_keys_head = next;
	}
	pthread_mutex_unlock(&_input_lock);
}

void pre2_pause(int paused) {
	_paused = paused;
}

void pre2_quit() {
	_quit = 1;
	_paused = 0;
}

int pre2_ended() {
	return _ended;
}

const char *pre2_error() {
	return _error;
}

void pre2_audio(uint8_t *buf, int len) {
	pthread_mutex_lock(&_audio_lock);
	if (_audio_cb && !_paused) {
		_audio_cb(_audio_param, buf, len);
	} else {
		memset(buf, 0, len);
	}
	pthread_mutex_unlock(&_audio_lock);
}

/* ---------- JNI (hu.otthon.launcher.games.Pre2Native) ---------- */

#ifndef PRE2_HOST
#include <jni.h>

#define JNI_FN(name) Java_hu_otthon_launcher_games_Pre2Native_##name

JNIEXPORT jint JNICALL JNI_FN(start)(JNIEnv *env, jclass cls, jstring path, jint w, jint h, jint cheats) {
	const char *p = (*env)->GetStringUTFChars(env, path, 0);
	if (!p) {
		return -1;
	}
	const int r = pre2_start(p, w, h, cheats);
	(*env)->ReleaseStringUTFChars(env, path, p);
	return r;
}

JNIEXPORT jint JNICALL JNI_FN(width)(JNIEnv *env, jclass cls) {
	return pre2_width();
}

JNIEXPORT jint JNICALL JNI_FN(height)(JNIEnv *env, jclass cls) {
	return pre2_height();
}

JNIEXPORT jint JNICALL JNI_FN(takeFrame)(JNIEnv *env, jclass cls, jobject buf, jint wait_ms) {
	uint32_t *dst = (uint32_t *)(*env)->GetDirectBufferAddress(env, buf);
	const jlong cap = (*env)->GetDirectBufferCapacity(env, buf);
	if (!dst || cap < (jlong)pre2_width() * pre2_height() * 4) {
		return pre2_ended() ? -1 : 0;
	}
	return pre2_take_frame(dst, wait_ms);
}

JNIEXPORT void JNICALL JNI_FN(key)(JNIEnv *env, jclass cls, jint key, jboolean down) {
	pre2_key(key, down ? 1 : 0);
}

JNIEXPORT void JNICALL JNI_FN(pause)(JNIEnv *env, jclass cls, jboolean paused) {
	pre2_pause(paused ? 1 : 0);
}

JNIEXPORT void JNICALL JNI_FN(quit)(JNIEnv *env, jclass cls) {
	pre2_quit();
}

JNIEXPORT jstring JNICALL JNI_FN(error)(JNIEnv *env, jclass cls) {
	return (*env)->NewStringUTF(env, pre2_error());
}

JNIEXPORT void JNICALL JNI_FN(audio)(JNIEnv *env, jclass cls, jobject buf, jint len) {
	uint8_t *p = (uint8_t *)(*env)->GetDirectBufferAddress(env, buf);
	const jlong cap = (*env)->GetDirectBufferCapacity(env, buf);
	if (!p || cap < len) {
		return;
	}
	pre2_audio(p, len);
}
#endif
