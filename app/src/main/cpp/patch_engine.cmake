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
