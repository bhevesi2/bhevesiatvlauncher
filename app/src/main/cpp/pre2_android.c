/*
 * Prehistorik 2 on the TV: the platform side of Gregory Montoir's rewrite of the game's engine
 * ("blues", fetched at build time, see CMakeLists.txt). The engine runs on a thread of its own and
 * calls the functions below (struct sys_t) for the picture, the sound and the keys:
 *
 *  - the picture is put together here, in software, as the SDL2 version draws it (the level's
 *    background, then the sprites over it with their colour key), and handed over one frame at a
 *    time; the screen (Pre2Activity) scales it up on the GPU;
 *  - the sound is mixed by the engine's own mixer when the screen's sound thread asks for more;
 *  - the keys come from the screen as presses and releases, taken when the game looks for them,
 *    so a key held down does not press again what the game has already let go of;
 *  - the engine's fatal errors (a file missing) end the game, not the app: its exit() comes here.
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
#include "mixer.h"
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
extern struct game_t game_p2;

#define MAX_SPRITES 256
#define COPPER_BARS_H 80
static const int FADE_STEPS = 16;

/* ---------- the picture ---------- */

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
	bool xflip;
};

static int _w, _h;
static uint32_t _screen_pal[256];   /* the background's colours (copy_bitmap) */
static uint8_t _sheet_rgb[256 * 3]; /* the sprites' colours, as SDL's palette */
static uint32_t *_bg;               /* the background, in colour */
static uint32_t *_out;              /* a frame being put together */
static struct sheet_t _sheets[RENDER_SPR_COUNT];
static struct sprite_t _sprites[MAX_SPRITES];
static int _sprites_count;
static struct sys_rect_t _clip;
static int _shake_dx, _shake_dy;
static int _copper_key = -1;
static uint32_t _copper_pal[COPPER_BARS_H];

/* the frame for the screen, and the state the screen asks about */
static pthread_mutex_t _frame_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t _frame_cond = PTHREAD_COND_INITIALIZER;
static uint32_t *_front;
static uint32_t _front_seq, _taken_seq;
static volatile int _ended;
static char _error[256];

/* bytes in memory R, G, B, A: what the screen uploads as RGBA */
static inline uint32_t rgba(int r, int g, int b) {
	return 0xFF000000u | ((uint32_t)b << 16) | ((uint32_t)g << 8) | (uint32_t)r;
}

static void present(const uint32_t *buf) {
	pthread_mutex_lock(&_frame_lock);
	if (_front) {
		memcpy(_front, buf, (size_t)_w * _h * sizeof(uint32_t));
		++_front_seq;
		pthread_cond_broadcast(&_frame_cond);
	}
	pthread_mutex_unlock(&_frame_lock);
}

/* ---------- keys, pause, quit ---------- */

#define QUEUE_SIZE 64
static pthread_mutex_t _input_lock = PTHREAD_MUTEX_INITIALIZER;
static struct { int key; int down; } _queue[QUEUE_SIZE];
static int _queue_head, _queue_tail;
static volatile int _quit;
static volatile int _paused;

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

static void apply_key(int key, int down, struct input_t *in) {
	uint8_t bit = 0;
	switch (key) {
	case PRE2_KEY_LEFT:  bit = INPUT_DIRECTION_LEFT; break;
	case PRE2_KEY_RIGHT: bit = INPUT_DIRECTION_RIGHT; break;
	case PRE2_KEY_UP:    bit = INPUT_DIRECTION_UP; break;
	case PRE2_KEY_DOWN:  bit = INPUT_DIRECTION_DOWN; break;
	case PRE2_KEY_SPACE: in->space = down; break;
	case PRE2_KEY_JUMP:  in->jump = down; break;
	case PRE2_KEY_1:     in->digit1 = down; break;
	case PRE2_KEY_2:     in->digit2 = down; break;
	case PRE2_KEY_3:     in->digit3 = down; break;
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
	while (_queue_tail != _queue_head) {
		apply_key(_queue[_queue_tail].key, _queue[_queue_tail].down, &g_sys.input);
		_queue_tail = (_queue_tail + 1) % QUEUE_SIZE;
	}
	pthread_mutex_unlock(&_input_lock);
}

/* ---------- sound ---------- */

static pthread_mutex_t _audio_lock = PTHREAD_MUTEX_INITIALIZER;
static sys_audio_cb _audio_cb;
static void *_audio_param;

/* ---------- the engine's exit() ---------- */

static jmp_buf _exit_jmp;
static volatile int _in_game;
static pthread_t _thread;
static int _thread_started;

void pre2_exit(int code) {
	if (_in_game) {
		longjmp(_exit_jmp, code == 0 ? 1 : code);
	}
	_exit(code);
}

/* ---------- struct sys_t ---------- */

static void a_init() {
	_w = _h = 0;
	memset(_screen_pal, 0, sizeof(_screen_pal));
	memset(_sheet_rgb, 0, sizeof(_sheet_rgb));
	memset(_sheets, 0, sizeof(_sheets));
	_sprites_count = 0;
	_shake_dx = _shake_dy = 0;
	_copper_key = -1;
}

static void a_fini() {
	for (int i = 0; i < RENDER_SPR_COUNT; ++i) {
		free(_sheets[i].r);
		free(_sheets[i].data);
	}
	memset(_sheets, 0, sizeof(_sheets));
	free(_bg);
	_bg = 0;
	free(_out);
	_out = 0;
}

static void a_set_screen_size(int w, int h, const char *caption, int scale, const char *filter, bool fullscreen) {
	_w = w;
	_h = h;
	_bg = (uint32_t *)calloc((size_t)w * h, sizeof(uint32_t));
	_out = (uint32_t *)calloc((size_t)w * h, sizeof(uint32_t));
	if (!_bg || !_out) {
		print_error("Failed to allocate screen buffer");
	}
	for (int i = 0; i < w * h; ++i) {
		_bg[i] = rgba(0, 0, 0);
	}
	_clip.x = _clip.y = 0;
	_clip.w = w;
	_clip.h = h;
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
	for (int i = 0; i < RENDER_SPR_COUNT; ++i) {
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

static void a_copy_bitmap(const uint8_t *p, int w, int h) {
	if (!_bg) {
		return;
	}
	if (w != _w || h != _h) {
		for (int i = 0; i < _w * _h; ++i) {
			_bg[i] = rgba(0, 0, 0);
		}
		const int ox = (_w - w) / 2;
		const int oy = (_h - h) / 2;
		for (int j = 0; j < h; ++j) {
			for (int i = 0; i < w; ++i) {
				const int x = ox + i, y = oy + j;
				const uint8_t c = *p++;
				if (x >= 0 && x < _w && y >= 0 && y < _h) {
					_bg[y * _w + x] = _screen_pal[c];
				}
			}
		}
	} else if (_copper_key != -1) {
		for (int j = 0; j < _h; ++j) {
			const int color = (j * 200 / _h) / 2;
			for (int i = 0; i < _w; ++i) {
				const uint8_t c = p[i];
				_bg[j * _w + i] = (color < COPPER_BARS_H && c == _copper_key) ? _copper_pal[color] : _screen_pal[c];
			}
			p += _w;
		}
	} else {
		for (int i = 0; i < _w * _h; ++i) {
			_bg[i] = _screen_pal[p[i]];
		}
	}
}

static void clear_out() {
	const uint32_t black = rgba(0, 0, 0);
	for (int i = 0; i < _w * _h; ++i) {
		_out[i] = black;
	}
}

/* the background at (dx, dy), clipped to the screen */
static void draw_bg(int dx, int dy) {
	for (int y = 0; y < _h; ++y) {
		const int sy = y - dy;
		if (sy < 0 || sy >= _h) {
			continue;
		}
		int x0 = dx < 0 ? 0 : dx;
		int x1 = dx > 0 ? _w : _w + dx;
		if (x1 > _w) {
			x1 = _w;
		}
		if (x1 > x0) {
			memcpy(&_out[y * _w + x0], &_bg[sy * _w + (x0 - dx)], (size_t)(x1 - x0) * sizeof(uint32_t));
		}
	}
}

static void draw_sprite(const struct sprite_t *spr) {
	const struct sheet_t *sheet = &_sheets[spr->sheet];
	if (!sheet->data || spr->num < 0 || spr->num >= sheet->count) {
		return;
	}
	const struct sys_rect_t *r = &sheet->r[spr->num];
	const int x = spr->x + _shake_dx;
	const int y = spr->y + _shake_dy;
	int cx0 = _clip.x < 0 ? 0 : _clip.x;
	int cy0 = _clip.y < 0 ? 0 : _clip.y;
	int cx1 = MIN(_clip.x + _clip.w, _w);
	int cy1 = MIN(_clip.y + _clip.h, _h);
	for (int j = 0; j < r->h; ++j) {
		const int dy = y + j;
		const int sy = r->y + j;
		if (dy < cy0 || dy >= cy1 || sy < 0 || sy >= sheet->h) {
			continue;
		}
		const uint8_t *src = sheet->data + sy * sheet->w;
		uint32_t *dst = _out + dy * _w;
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

static void a_update_screen() {
	if (!_out) {
		return;
	}
	clear_out();
	draw_bg(_shake_dx, _shake_dy);
	for (int i = 0; i < _sprites_count; ++i) {
		draw_sprite(&_sprites[i]);
	}
	present(_out);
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
		const int keep = 255 - alpha;
		for (int k = 0; k < _w * _h; ++k) {
			const uint32_t c = _bg[k];
			const uint32_t r = ((c & 255) * keep) / 255;
			const uint32_t g = (((c >> 8) & 255) * keep) / 255;
			const uint32_t b = (((c >> 16) & 255) * keep) / 255;
			_out[k] = 0xFF000000u | (b << 16) | (g << 8) | r;
		}
		present(_out);
		sleep_ms(30);
	}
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

static void a_transition_screen(enum sys_transition_e type, bool open) {
	if (!_out) {
		return;
	}
	const int step_w = MAX(1, _w / FADE_STEPS);
	const int step_h = MAX(1, _h / FADE_STEPS);
	struct sys_rect_t r;
	r.x = 0;
	r.w = 0;
	r.y = 0;
	r.h = (type == TRANSITION_CURTAIN) ? _h : 0;
	do {
		r.x = (_w - r.w) / 2;
		if (r.x < 0) {
			r.x = 0;
		}
		r.w += step_w;
		if (r.x + r.w > _w) {
			r.w = _w - r.x;
		}
		if (type == TRANSITION_SQUARE) {
			r.y = (_h - r.h) / 2;
			if (r.y < 0) {
				r.y = 0;
			}
			r.h += step_h;
			if (r.y + r.h > _h) {
				r.h = _h - r.y;
			}
		}
		clear_out();
		for (int y = r.y; y < r.y + r.h; ++y) {
			memcpy(&_out[y * _w + r.x], &_bg[y * _w + r.x], (size_t)r.w * sizeof(uint32_t));
		}
		present(_out);
		sleep_ms(30);
	} while (r.x > 0 && (type == TRANSITION_CURTAIN || r.y > 0) && !_quit);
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
	if (spr_type < 0 || spr_type >= RENDER_SPR_COUNT) {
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
	if (spr_type < 0 || spr_type >= RENDER_SPR_COUNT) {
		return;
	}
	struct sheet_t *sheet = &_sheets[spr_type];
	free(sheet->r);
	free(sheet->data);
	memset(sheet, 0, sizeof(*sheet));
}

static void a_render_add_sprite(int spr_type, int frame, int x, int y, int xflip) {
	if (_sprites_count >= MAX_SPRITES || spr_type < 0 || spr_type >= RENDER_SPR_COUNT) {
		return;
	}
	struct sprite_t *spr = &_sprites[_sprites_count++];
	spr->sheet = spr_type;
	spr->num = frame;
	spr->x = x;
	spr->y = y;
	spr->xflip = xflip != 0;
}

static void a_render_clear_sprites() {
	_sprites_count = 0;
}

static void a_render_set_sprites_clipping_rect(int x, int y, int w, int h) {
	_clip.x = x;
	_clip.y = y;
	_clip.w = w;
	_clip.h = h;
}

static void a_print_log(FILE *fp, const char *s) {
	if (fp == stderr) {
		LOGW("%s", s);
		snprintf(_error, sizeof(_error), "%s", s);
	} else {
		LOGI("%s", s);
	}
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
	.copy_bitmap = a_copy_bitmap,
	.update_screen = a_update_screen,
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
	.print_log = a_print_log,
};

/* ---------- the game's thread ---------- */

static char _data_path[1024];

static void *run_game(void *arg) {
	_in_game = 1;
	if (setjmp(_exit_jmp) == 0) {
		g_sys.init();
		g_sys.set_screen_size(GAME_SCREEN_W, GAME_SCREEN_H, game_p2.name, 1, 0, true);
		game_p2.res_init(_data_path, GAME_SCREEN_W * GAME_SCREEN_H);
		game_p2.snd_init();
		g_mix.init();
		game_p2.run();
		g_mix.fini();
		game_p2.snd_fini();
		game_p2.res_fini();
		g_sys.fini();
	} else {
		/* the engine gave up (its print_error): what it said is in _error; the process ends with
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
	memset(&g_options, 0, sizeof(g_options));
	g_options.start_xpos16 = -1;
	g_options.start_ypos16 = -1;
	g_options.cheats = cheats;
	/* as the engine aligns a size asked for: whole tiles, never smaller than the original */
	g_options.screen_w = MAX(320, (screen_w + 15) & ~15);
	g_options.screen_h = MAX(200, screen_h);
	_error[0] = 0;
	_ended = 0;
	_quit = 0;
	_paused = 0;
	_queue_head = _queue_tail = 0;
	_start_ms = now_ms();
	_paused_ms = 0;
	_front = (uint32_t *)calloc((size_t)g_options.screen_w * g_options.screen_h, sizeof(uint32_t));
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
	return g_options.screen_w;
}

int pre2_height() {
	return g_options.screen_h;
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
		memcpy(dst, _front, (size_t)g_options.screen_w * g_options.screen_h * sizeof(uint32_t));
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
	const int next = (_queue_head + 1) % QUEUE_SIZE;
	if (next != _queue_tail) {
		_queue[_queue_head].key = key;
		_queue[_queue_head].down = down;
		_queue_head = next;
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
