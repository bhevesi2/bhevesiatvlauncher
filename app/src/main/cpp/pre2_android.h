/* What the screen (Pre2Activity, through Pre2Native) can do with the game. */
#ifndef PRE2_ANDROID_H__
#define PRE2_ANDROID_H__

#include <stdint.h>

/* the keys, as Pre2Native.kt numbers them */
#define PRE2_KEY_LEFT  1
#define PRE2_KEY_RIGHT 2
#define PRE2_KEY_UP    3
#define PRE2_KEY_DOWN  4
#define PRE2_KEY_SPACE 5
#define PRE2_KEY_JUMP  6
#define PRE2_KEY_1     7
#define PRE2_KEY_2     8
#define PRE2_KEY_3     9
#define PRE2_KEY_QUIT  10
/* a hex digit for the code screen: PRE2_KEY_HEX + '0'...'9', 'a'...'f' */
#define PRE2_KEY_HEX   256

/* starts the game on its own thread, reading the data files in [data_path]; 0 when it started */
int pre2_start(const char *data_path, int screen_w, int screen_h, int cheats);
/* the game's screen, as the engine took it (whole tiles) */
int pre2_width();
int pre2_height();
/* the newest frame into [dst] (width * height RGBA pixels): 1 a new one, 0 none yet, -1 the game ended */
int pre2_take_frame(uint32_t *dst, int wait_ms);
void pre2_key(int key, int down);
void pre2_pause(int paused);
void pre2_quit();
int pre2_ended();
/* why the game stopped, when it was an error; empty otherwise */
const char *pre2_error();
/* the next [len] bytes of sound: 16-bit mono at 22050 Hz */
void pre2_audio(uint8_t *buf, int len);

#endif
