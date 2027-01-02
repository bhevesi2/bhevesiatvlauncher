# Changes to the engine for a screen wider than the original's 320 pixels, made on a copy of its
# sources (the fetched ones stay as they are): each replacement must match exactly once, or the
# build stops, so a different engine version cannot be patched by accident.
#
# The engine fills a fixed number of slots with what is near the screen; on a 432-pixel screen
# more is near it, and what found no slot was not drawn (and did not move or collide):
#  - moving platforms and decors: 7 slots for up to 16 platforms, so platforms came out in parts;
#  - monsters: 12 slots, and a monster counted as "visible" anywhere in the level (a distance in
#    tiles was compared with the screen's width in pixels), so far ones took the slots of the
#    ones in sight;
#  - the camera's right end (the fork's change lets it scroll past the level's end once the
#    player has left the first screen): back to the original's, the level's width.
#
# And one that is not about the width: a hidden platform (blocks found by hitting them) came out
# one block at a time. The original, hit on one block, takes out every hidden block connected to
# it (8-adjacency, a flood fill: DOS code at 1030:89F0, as missingno7/pre2_port recovered it);
# the rewrite only counted the direct neighbours. The found blocks are also drawn at once.

function(engine_replace file old new)
    file(READ "${ENGINE}/${file}" text)
    string(FIND "${text}" "${old}" first)
    if(first EQUAL -1)
        message(FATAL_ERROR "patch_engine: not found in ${file}: ${old}")
    endif()
    string(LENGTH "${old}" len)
    math(EXPR after "${first} + ${len}")
    string(SUBSTRING "${text}" ${after} -1 rest)
    string(FIND "${rest}" "${old}" second)
    if(NOT second EQUAL -1)
        message(FATAL_ERROR "patch_engine: more than once in ${file}: ${old}")
    endif()
    string(REPLACE "${old}" "${new}" text "${text}")
    file(WRITE "${ENGINE}/${file}" "${text}")
endfunction()

engine_replace(p2/game.h "#define MONSTERS_COUNT 12" "#define MONSTERS_COUNT 24")
engine_replace(p2/game.h "#define DECOR_COUNT 7" "#define DECOR_COUNT 16")
engine_replace(p2/monsters.c "if (dx < -2 || dx > (TILEMAP_SCREEN_W + 2)) {" "if (dx < -2 || dx > (TILEMAP_SCREEN_W / 16 + 2)) {")
engine_replace(p2/monsters.c "if (dy < -2 || dy > (TILEMAP_SCREEN_H + 2)) {" "if (dy < -2 || dy > (TILEMAP_SCREEN_H / 16 + 2)) {")
engine_replace(p2/level.c "	int end_x;
	if (g_vars.objects_tbl[PLAYER_OFFSET].x_pos >> 4 > TILEMAP_SCREEN_W / 16) {
		int level_w = g_vars.level_num != 1 ? 256 : 128;
		end_x = level_w - (TILEMAP_SCREEN_W / 16);
	} else {
		end_x = g_res.level.tilemap_w;
	}
	return end_x;" "	int x;
	if ((g_vars.objects_tbl[PLAYER_OFFSET].x_pos >> 4) > g_res.level.tilemap_w + 20) {
		x = 256; /* gate */
	} else {
		x = g_res.level.tilemap_w + 20;
	}
	return x - (TILEMAP_SCREEN_W / 16);")

engine_replace(p2/level.c "	level_set_tile(pos, bonus->tile_num1);
	int8_t al = (pos & 0xFF) - g_vars.tilemap.x;" "	level_set_tile(pos, bonus->tile_num1);
	g_vars.redraw_cache = true;
	int8_t al = (pos & 0xFF) - g_vars.tilemap.x;")
engine_replace(p2/level.c "		memset(g_vars.level_bonuses_count_tbl, 0, 80);
		int count = 0;
		const uint16_t pos = bonus->pos;
		for (int j = 0; j < MAX_LEVEL_BONUSES; ++j) {
			struct level_bonus_t *bonus2 = &g_res.level.bonuses_tbl[j];
			if (bonus2->pos == 0xFFFF || bonus2->pos == pos) {
				continue;
			}
			if (abs((bonus2->pos & 0xFF) - bonus_x) > 1) {
				continue;
			}
			if (abs((bonus2->pos >> 8) - bonus_y) > 1) {
				continue;
			}
			if (g_vars.level_bonuses_count_tbl[j] == 0) {
				++g_vars.level_bonuses_count_tbl[j];
				++g_vars.level_current_secrets_count;
				++count;
			}
		}
		if (count == 0) {
			return true;
		}" "		/* every hidden block connected to this one comes out with it (the original's flood fill) */
		memset(g_vars.level_bonuses_count_tbl, 0, 80);
		uint16_t stack[MAX_LEVEL_BONUSES + 1];
		int sp = 0;
		stack[sp++] = (uint16_t)((bonus_y << 8) | bonus_x);
		while (sp > 0) {
			const uint16_t cur = stack[--sp];
			for (int j = 0; j < MAX_LEVEL_BONUSES; ++j) {
				struct level_bonus_t *bonus2 = &g_res.level.bonuses_tbl[j];
				const uint16_t pos2 = bonus2->pos;
				if (pos2 == 0xFFFF || pos2 == cur || g_vars.level_bonuses_count_tbl[j] != 0) {
					continue;
				}
				if (abs((pos2 & 0xFF) - (cur & 0xFF)) > 1 || abs((pos2 >> 8) - (cur >> 8)) > 1) {
					continue;
				}
				g_vars.level_bonuses_count_tbl[j] = 1;
				++g_vars.level_current_secrets_count;
				if (sp < MAX_LEVEL_BONUSES + 1) {
					stack[sp++] = pos2;
				}
				level_update_found_bonus_tile(bonus2);
			}
		}
		g_vars.redraw_cache = true;
		return true;")

# The "drawn this frame" flag (0x2000 in an object's spr_num) was set when a sprite was drawn but never
# cleared: the original clears it for every object before drawing (1020:2732). Monsters rely on it to be
# removed once they leave the screen, and a killed monster falls until it is off screen, so every monster
# seen once kept its slot for the rest of the level: once the slots were full, the next monsters never
# appeared. Thrown axes that flew off screen kept their slots the same way. With the flag right again:
#  - the foreground tiles are drawn only around the objects on screen, as the original does (1020:3721),
#    not over the whole screen, which hid items and bonuses behind them;
#  - the monster types that tested an unused field (data.m.flags 0x20) in its place test the flag
#    (types 9, 11, 12: a type 12 monster ran out of time even on screen).
# And small monster fixes from the same disassembly: type 4 measures its distance from its rotation
# anchor, type 5 levels off, type 0 keeps its flags, type 2 and the orbs use signed bytes, type 10 faces
# the player, type 12 limit. These follow Prehistorik 2 Reboot (github.com/ZoliQua/Prehistorik-2-Reboot,
# MIT for its fixes), which compared the same engine with the DOS executable routine by routine.
engine_replace(p2/level.c "		if (obj->hit_counter != 0) {
			--obj->hit_counter;
		}
		print_debug(DBG_GAME, \"draw obj"
	"		obj->spr_num &= ~0x2000; /* drawn this frame: set again below only if the sprite is drawn */
		if (obj->hit_counter != 0) {
			--obj->hit_counter;
		}
		print_debug(DBG_GAME, \"draw obj")
engine_replace(p2/level.c "	uint16_t offset = (g_vars.tilemap.y << 8) | g_vars.tilemap.x;
	for (int y = 0; y < (TILEMAP_SCREEN_H / 16) + 1; ++y) {
		for (int x = 0; x < (TILEMAP_SCREEN_W / 16) + 1; ++x) {
			const uint8_t tile_num = level_get_tile(offset + x);
			if (g_res.level.tile_attributes2[tile_num] & 0x40) {
				level_draw_front_tile(tile_num, x, y);
			}
		}
		offset += 256;
	}"
	"	/* only around the objects drawn this frame, as the original (1020:3721): 4 columns, 3 or 4 rows */
	enum { MAX_COLS = 64, MAX_ROWS = 16 };
	const int screen_cols = MIN(TILEMAP_SCREEN_W / 16 + 1, MAX_COLS);
	const int screen_rows = MIN(TILEMAP_SCREEN_H / 16 + 1, MAX_ROWS);
	uint8_t drawn[MAX_ROWS][MAX_COLS];
	memset(drawn, 0, sizeof(drawn));
	for (int i = 0; i < OBJECTS_COUNT; ++i) {
		const struct object_t *obj = &g_vars.objects_tbl[i];
		if (obj->spr_num == 0xFFFF || (obj->spr_num & 0x2000) == 0) {
			continue;
		}
		const int col = (obj->x_pos >> 4) - g_vars.tilemap.x;
		int row = (obj->y_pos >> 4) - 1 - g_vars.tilemap.y;
		int rows = 3;
		if ((obj->y_pos & 15) != 0) {
			++row;
			rows = 4;
		}
		for (; rows != 0; --rows, --row) {
			if (row < 0 || row >= screen_rows) {
				continue;
			}
			for (int x = col - 2; x <= col + 1; ++x) {
				if (x < 0 || x >= screen_cols || drawn[row][x]) {
					continue;
				}
				const uint8_t tile_num = level_get_tile(((g_vars.tilemap.y + row) << 8) + g_vars.tilemap.x + x);
				if (g_res.level.tile_attributes2[tile_num] & 0x40) {
					drawn[row][x] = 1;
					level_draw_front_tile(tile_num, x, row);
				}
			}
		}
	}")
engine_replace(p2/monsters.c "	step >>= 2;
	uint8_t radius = step;"
	"	const int8_t s = ((int8_t)(uint8_t)step) >> 2; /* low byte, signed (1020:7fd9) */
	uint8_t radius = s;")
engine_replace(p2/monsters.c "			radius += step;"
	"			radius += s;")
engine_replace(p2/monsters.c "			m->flags = 8;
			obj->data.m.state = 1;"
	"			m->flags |= 8; /* 1020:7cab */
			obj->data.m.state = 1;")
engine_replace(p2/monsters.c "			if (m->type2.y_range >= dy) {"
	"			if ((int8_t)m->type2.y_range >= (int8_t)dy) { /* signed 8-bit (1020:7c59) */")
engine_replace(p2/monsters.c "static void monster_func1_type4(struct object_t *obj) {
	monster_func1_helper(obj, obj->x_pos, obj->y_pos);
	struct level_monster_t *m = obj->data.m.ref;"
	"static void monster_func1_type4(struct object_t *obj) {
	struct level_monster_t *m = obj->data.m.ref;
	monster_func1_helper(obj, m->x_pos, m->y_pos); /* from the rotation anchor (1020:7adf) */")
engine_replace(p2/monsters.c "			obj->data.m.state = 11;
			obj->data.m.y_velocity = 10;"
	"			monster_change_next_anim(obj); /* levels off (1020:7abb) */
			obj->data.m.state = 11;
			obj->data.m.y_velocity = 0;")
engine_replace(p2/monsters.c "		if ((m->flags & 1) != 0 && ((obj->data.m.flags & 0x20) != 0 || g_vars.objects_tbl[PLAYER_OFFSET].y_pos >= obj->y_pos)) {
			if (obj->data.m.y_velocity < 240) {
				obj->data.m.y_velocity += 15;
			}
		} else {
			monster_reset(obj, m);
		}"
	"		monster_update_y_velocity(obj, m); /* 1020:7712 */")
engine_replace(p2/monsters.c "		if ((obj->data.m.flags & 0x20) != 0 || g_vars.objects_tbl[PLAYER_OFFSET].y_pos >= obj->y_pos) {
			if (obj->data.m.y_velocity < 240) {
				obj->data.m.y_velocity += 15;
			}
		} else {
			monster_reset(obj, m);
		}"
	"		monster_update_y_velocity(obj, m); /* 1020:765d */")
engine_replace(p2/monsters.c "		if (obj->data.m.flags & 0x20) {"
	"		if (obj->spr_num & 0x2000) { /* on screen this frame (1020:75ec) */")
engine_replace(p2/monsters.c "	obj->data.m.x_velocity = 0;
	uint8_t bh"
	"	obj->data.m.x_velocity = (g_vars.objects_tbl[PLAYER_OFFSET].x_pos < obj->x_pos) ? -1 : 0; /* -1 faces left (1020:7e0c) */
	uint8_t bh")
engine_replace(p2/monsters.c "	if (dx <= TILEMAP_SCREEN_W) {
		const int dy = g_vars.objects_tbl[PLAYER_OFFSET].y_pos - m->y_pos;"
	"	if (dx < TILEMAP_SCREEN_W) { /* 1020:7d34 */
		const int dy = g_vars.objects_tbl[PLAYER_OFFSET].y_pos - m->y_pos;")

# A level that begins while the last one ended in the middle of a swing of the club: the swing's
# flag stayed set while the player's own data, its animation too, was cleared, and the first
# moment of the new level read an animation that is not there (a crash; the DOS game read on from
# address 0 and nobody noticed). The swing ends with the level, and the player always has one.
engine_replace(p2/level.c "	memset(&g_vars.objects_tbl[PLAYER_OFFSET], 0, sizeof(struct object_t) * (OBJECTS_COUNT - 1));"
	"	memset(&g_vars.objects_tbl[PLAYER_OFFSET], 0, sizeof(struct object_t) * (OBJECTS_COUNT - 1));
	g_vars.objects_tbl[PLAYER_OFFSET].data.p.anim = object_anim_tbl[0];
	g_vars.player_anim_0x40_flag = 0;
	g_vars.player_club_anim_duration = 0;")
