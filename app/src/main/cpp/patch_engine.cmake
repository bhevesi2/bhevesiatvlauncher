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
