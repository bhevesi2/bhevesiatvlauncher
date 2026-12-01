package hu.otthon.launcher.home

import hu.otthon.launcher.HomeActivity

/**
 * One part of the home screen's work ([RecoController], [TopBar], [NowPlayingCard], [CornerButtons],
 * [KidsController], [FavoritesRow], [FocusMemory]). The screen builds the views and passes the keys
 * on; a part keeps its own state and works on the screen's views inside `with(h)`.
 */
abstract class HomePart(protected val h: HomeActivity)
