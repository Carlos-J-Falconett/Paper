@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.paper.reader

import com.paper.reader.reader.common.OpeningHandover
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.EnterTransition
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.feature.contents.ContentsArrival
import com.paper.reader.feature.contents.ContentsArrivals
import com.paper.reader.feature.contents.ContentsScreen
import com.paper.reader.feature.reading.BookmarksScreen
import com.paper.reader.feature.reading.ReadingScreen
import com.paper.reader.feature.series.SeriesDetailScreen
import com.paper.reader.feature.server.ServerBrowserScreen
import com.paper.reader.feature.settings.FlaggedItemsScreen
import com.paper.reader.feature.settings.ManageDownloadsScreen
import com.paper.reader.feature.settings.SettingsScreen
import com.paper.reader.feature.shelf.ShelfScreen
import com.paper.reader.reader.common.ReaderHostScreen

object PaperRoutes {
    const val SHELVES = "shelves"
    const val READING = "reading"
    const val SETTINGS = "settings"
    const val SERVER_BROWSER = "server_browser"
    const val MANAGE_DOWNLOADS = "manage_downloads"
    const val FLAGGED_ITEMS = "flagged_items"
    const val BOOKMARKS = "bookmarks"
    const val SERIES_DETAIL = "series_detail/{seriesLocalId}"
    const val CONTENTS = "contents/{isRemote}/{seriesKey}"
    const val READER = "reader/{mode}/{itemId}?page={page}&sub={sub}"

    fun seriesDetail(seriesLocalId: String) = "series_detail/${Uri.encode(seriesLocalId)}"
    fun contents(isRemote: Boolean, seriesKey: String) = "contents/$isRemote/${Uri.encode(seriesKey)}"
    fun reader(mode: String, itemId: String, page: Int? = null, sub: Float? = null): String {
        val base = "reader/$mode/${Uri.encode(itemId)}"
        return if (page == null && sub == null) base
        else "$base?page=${page ?: -1}&sub=${sub ?: -1f}"
    }
}

private enum class RootTab(val route: String, val label: String, val icon: ImageVector) {
    SHELVES(PaperRoutes.SHELVES, "Shelves", Icons.AutoMirrored.Filled.LibraryBooks),
    READING(PaperRoutes.READING, "Reading", Icons.AutoMirrored.Filled.MenuBook),
    SETTINGS(PaperRoutes.SETTINGS, "Settings", Icons.Default.Settings)
}

@Composable
fun PaperAppShell(container: AppContainer) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // The shelf's opening animation takes the whole screen, as the reader it hands over to does.
    var shelfOpening by remember { mutableStateOf(false) }
    // It stays full screen beneath the screen it opened while that fades in, and gets its bars
    // back only when it is shown again.
    LaunchedEffect(currentRoute) { if (currentRoute == PaperRoutes.SHELVES) shelfOpening = false }

    // Quietly sync incremental catalog updates & cache missing covers on launch without showing
    // a loading spinner over the already-cached shelf.
    LaunchedEffect(Unit) {
        if (container.tokenStore.getPublicToken().isNotBlank() || container.sourceManager.currentAccounts().isNotEmpty()) {
            container.catalogRepository.syncCatalog(userInitiated = false)
        } else {
            container.catalogRepository.recheckReachabilityOnForeground()
        }
    }

    fun openTarget(target: OpenTarget) {
        // A second tap while the first opening is under way (the screen tapped stays tappable as
        // it fades out) would stack a second reader or chapter list, which Back then reveals.
        val opening = when (target) {
            is OpenTarget.LocalChapter, is OpenTarget.StreamPages, is OpenTarget.StreamEpub -> PaperRoutes.READER
            is OpenTarget.MangaContents -> PaperRoutes.CONTENTS
            else -> null
        }
        if (opening != null && navController.currentDestination?.route == opening) return
        when (target) {
            is OpenTarget.LocalChapter ->
                navController.navigate(PaperRoutes.reader("local", target.chapterId, target.initialPage, target.initialSubFraction))
            is OpenTarget.StreamPages ->
                navController.navigate(PaperRoutes.reader("stream_pages", target.serverItemId, target.initialPage))
            is OpenTarget.StreamEpub ->
                navController.navigate(PaperRoutes.reader("stream_epub", target.serverItemId, target.initialPage, target.initialSubFraction))
            is OpenTarget.MangaContents ->
                navController.navigate(PaperRoutes.contents(target.isRemote, target.seriesKey))
            is OpenTarget.DownloadThenOpen, is OpenTarget.Unavailable -> Unit
        }
    }

    fun selectTab(tab: RootTab) {
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Each screen carries its own bars and padding, so a screen fading out keeps its own frame
    // (the reader stays full screen while the shelf, with its tab bar, appears beneath it). The
    // padding ignores whether the system bars are showing, so nothing shifts when they come back.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PaperColors.ReadingPage)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = PaperRoutes.SHELVES,
                // The shelf's opening animation ends on the reader's own page, so the reader takes
                // over at once; a cross-fade would blend two copies of the page and flicker.
                // The shelf's openings end on the next screen's own look (the reader's page, the
                // chapter list). That screen is opened just before the motion ends, stays invisible
                // while it builds, then fades in over the still-showing shelf as the motion lands.
                // A comic series' Contents opens at once and deals its chapters in over the shelf
                // itself, fading its own background in; the near-invisible fade only keeps the
                // shelf beneath until the deal is done.
                enterTransition = {
                    when {
                        !isShelfOpening(initialState.destination.route, targetState.destination.route) -> fadeIn(tween(NAV_FADE_MS))
                        targetState.destination.route == PaperRoutes.CONTENTS && ContentsArrivals.arriving ->
                            fadeIn(tween(ContentsArrival.SHELF_HOLD_MS, easing = LinearEasing), initialAlpha = 0.99f)
                        else -> fadeIn(tween(OpeningHandover.REVEAL_MS, delayMillis = OpeningHandover.NAV_LEAD_MS.toInt()))
                    }
                },
                exitTransition = {
                    if (isShelfOpening(initialState.destination.route, targetState.destination.route)) {
                        ExitTransition.KeepUntilTransitionsFinished
                    } else fadeOut(tween(NAV_FADE_MS))
                },
                // Back to the shelf: the screen being left is drawn on top when going back, so the
                // shelf builds fully visible beneath it, and the screen fades away once the shelf
                // is ready, rather than both fading at once while the shelf is still building.
                popEnterTransition = {
                    if (isShelfOpening(targetState.destination.route, initialState.destination.route)) {
                        EnterTransition.None
                    } else fadeIn(tween(NAV_FADE_MS))
                },
                popExitTransition = {
                    if (isShelfOpening(targetState.destination.route, initialState.destination.route)) {
                        fadeOut(tween(SHELF_RETURN_FADE_MS, delayMillis = SHELF_RETURN_BUILD_MS))
                    } else fadeOut(tween(NAV_FADE_MS))
                }
            ) {
                composable(PaperRoutes.SHELVES) {
                    // The shelf's opening animation takes the whole screen, as the reader it hands over to does.
                    TabScreen(PaperRoutes.SHELVES, ::selectTab, fullScreen = shelfOpening) {
                        ShelfScreen(
                            container = container,
                            onOpenTarget = ::openTarget,
                            onOpeningFullScreen = { shelfOpening = it },
                            onOpenLocalSeriesDetail = { id -> navController.navigate(PaperRoutes.seriesDetail(id)) },
                            onOpenServerBrowser = { navController.navigate(PaperRoutes.SERVER_BROWSER) }
                        )
                    }
                }

                composable(PaperRoutes.READING) {
                    TabScreen(PaperRoutes.READING, ::selectTab) {
                        ReadingScreen(
                            container = container,
                            onOpenTarget = ::openTarget,
                            onOpenBookmarks = { navController.navigate(PaperRoutes.BOOKMARKS) }
                        )
                    }
                }

                composable(PaperRoutes.BOOKMARKS) { entry ->
                    PlainScreen {
                        BookmarksScreen(
                            container = container,
                            onBack = { navController.popIfCurrent(entry) },
                            onOpenTarget = ::openTarget
                        )
                    }
                }

                composable(PaperRoutes.SETTINGS) {
                    TabScreen(PaperRoutes.SETTINGS, ::selectTab) {
                        SettingsScreen(
                            container = container,
                            onOpenServerBrowser = { navController.navigate(PaperRoutes.SERVER_BROWSER) },
                            onOpenManageDownloads = { navController.navigate(PaperRoutes.MANAGE_DOWNLOADS) },
                            onOpenFlaggedItems = { navController.navigate(PaperRoutes.FLAGGED_ITEMS) }
                        )
                    }
                }

                composable(PaperRoutes.SERVER_BROWSER) { entry ->
                    PlainScreen {
                        ServerBrowserScreen(
                            container = container,
                            onClose = { navController.popIfCurrent(entry) },
                            onOpenSettings = {
                                navController.navigate(PaperRoutes.SETTINGS) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenTarget = ::openTarget
                        )
                    }
                }

                composable(PaperRoutes.MANAGE_DOWNLOADS) { entry ->
                    PlainScreen {
                        ManageDownloadsScreen(
                            container = container,
                            onBack = { navController.popIfCurrent(entry) }
                        )
                    }
                }

                composable(PaperRoutes.FLAGGED_ITEMS) { entry ->
                    PlainScreen {
                        FlaggedItemsScreen(
                            container = container,
                            onBack = { navController.popIfCurrent(entry) },
                            onOpenTarget = ::openTarget
                        )
                    }
                }

                composable(
                    route = PaperRoutes.SERIES_DETAIL,
                    arguments = listOf(navArgument("seriesLocalId") { type = NavType.StringType })
                ) { entry ->
                    val seriesId = Uri.decode(entry.arguments?.getString("seriesLocalId").orEmpty())
                    PlainScreen {
                        SeriesDetailScreen(
                            seriesLocalId = seriesId,
                            container = container,
                            onBack = { navController.popIfCurrent(entry) },
                            onOpenTarget = ::openTarget
                        )
                    }
                }

                composable(
                    route = PaperRoutes.CONTENTS,
                    arguments = listOf(
                        navArgument("isRemote") { type = NavType.BoolType },
                        navArgument("seriesKey") { type = NavType.StringType }
                    )
                ) { entry ->
                    val isRemote = entry.arguments?.getBoolean("isRemote") ?: true
                    val seriesKey = Uri.decode(entry.arguments?.getString("seriesKey").orEmpty())
                    PlainScreen {
                        ContentsScreen(
                            seriesKey = seriesKey,
                            isRemote = isRemote,
                            container = container,
                            onBack = { navController.popIfCurrent(entry) },
                            onOpenTarget = ::openTarget,
                            onOpenLocalSeriesDetail = { id -> navController.navigate(PaperRoutes.seriesDetail(id)) }
                        )
                    }
                }

                composable(
                    route = PaperRoutes.READER,
                    arguments = listOf(
                        navArgument("mode") { type = NavType.StringType },
                        navArgument("itemId") { type = NavType.StringType },
                        navArgument("page") {
                            type = NavType.IntType
                            defaultValue = -1
                        },
                        navArgument("sub") {
                            type = NavType.FloatType
                            defaultValue = -1f
                        }
                    )
                ) { entry ->
                    val mode = entry.arguments?.getString("mode").orEmpty()
                    val itemId = Uri.decode(entry.arguments?.getString("itemId").orEmpty())
                    val pageArg = entry.arguments?.getInt("page")?.takeIf { it >= 0 }
                    val subArg = entry.arguments?.getFloat("sub")?.takeIf { it >= 0f }
                    val target = when (mode) {
                        "local" -> OpenTarget.LocalChapter(itemId, initialPage = pageArg, initialSubFraction = subArg)
                        "stream_pages" -> OpenTarget.StreamPages(itemId, initialPage = pageArg)
                        "stream_epub" -> OpenTarget.StreamEpub(itemId, initialPage = pageArg, initialSubFraction = subArg)
                        else -> OpenTarget.Unavailable("Unknown reader mode")
                    }
                    ReaderHostScreen(
                        initialTarget = target,
                        container = container,
                        onBack = { navController.popIfCurrent(entry) }
                    )
                }
            }
        }
    }
}

/**
 * A tab's screen: below the status bar, above the tab bar. [fullScreen] drops both, for the shelf's
 * openings. On a short screen (a phone turned sideways) the tabs move to a rail along the side,
 * leaving the screen's height to its content.
 */
@Composable
private fun TabScreen(
    route: String,
    onSelect: (RootTab) -> Unit,
    fullScreen: Boolean = false,
    content: @Composable () -> Unit
) {
    val configuration = LocalConfiguration.current
    val rail = !fullScreen && configuration.screenHeightDp < RAIL_BELOW_HEIGHT_DP &&
        configuration.screenWidthDp > configuration.screenHeightDp
    // One layout either way (the rail is only added before it), so the screen's state survives
    // the switch and turning the phone.
    Row(Modifier.fillMaxSize()) {
        if (rail) PaperNavRail(currentRoute = route, onSelect = onSelect)
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(
                        when {
                            fullScreen -> Modifier
                            rail -> Modifier
                                .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.only(WindowInsetsSides.Top + WindowInsetsSides.End + WindowInsetsSides.Bottom))
                                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End))
                            else -> Modifier.windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
                        }
                    )
            ) { content() }
            if (!fullScreen && !rail) PaperBottomNavBar(currentRoute = route, onSelect = onSelect)
        }
    }
}

/** Below this height (dp), on a screen wider than tall, the tabs go in a side rail. */
private const val RAIL_BELOW_HEIGHT_DP = 480

/** The tabs as a slim column down the start edge, for short landscape screens. */
@Composable
private fun PaperNavRail(currentRoute: String?, onSelect: (RootTab) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxHeight()
            .background(PaperColors.Chrome)
            .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start))
    ) {
        Column(
            modifier = Modifier.width(76.dp).fillMaxHeight(),
            verticalArrangement = Arrangement.Center
        ) {
            RootTab.entries.forEach { tab ->
                PaperTabItem(tab, currentRoute == tab.route, Modifier.fillMaxWidth(), onSelect)
            }
        }
        Box(Modifier.fillMaxHeight().width(1.5.dp).background(PaperColors.Ink))
    }
}

/** Any other screen: clear of both system bars. */
@Composable
private fun PlainScreen(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility)
    ) { content() }
}

@Composable
private fun PaperBottomNavBar(
    currentRoute: String?,
    onSelect: (RootTab) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(PaperColors.Chrome)
            .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
    ) {
        PaperHairlineDivider(thickness = 1.5.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            RootTab.entries.forEach { tab ->
                PaperTabItem(tab, currentRoute == tab.route, Modifier.weight(1f), onSelect)
            }
        }
    }
}

@Composable
private fun PaperTabItem(tab: RootTab, isSelected: Boolean, modifier: Modifier, onSelect: (RootTab) -> Unit) {
    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 56.dp)
            .background(if (isSelected) PaperColors.CoverPaper else PaperColors.Chrome)
            .clickable(role = Role.Tab) { onSelect(tab) }
            .semantics { selected = isSelected }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(
            imageVector = tab.icon,
            contentDescription = null,
            tint = if (isSelected) PaperColors.AccentTeal else PaperColors.QuietText,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = tab.label,
            fontFamily = PaperFonts.Literary,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 11.sp,
            color = if (isSelected) PaperColors.Ink else PaperColors.QuietText
        )
    }
}

/**
 * Leaves [entry] if it is still the screen in front. A second Back (a double tap, or the back
 * arrow tapped while the screen is already fading out) would otherwise pop the screen beneath it
 * too, and popping the shelf, the first screen, leaves nothing but the bare background.
 */
private fun NavController.popIfCurrent(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id && previousBackStackEntry != null) popBackStack()
}

/** Navigation Compose's own default cross-fade. */
private const val NAV_FADE_MS = 700
private const val SHELF_RETURN_BUILD_MS = 120
private const val SHELF_RETURN_FADE_MS = 280

/** Screens the shelf opens with an opening animation that hands over to them. */
private fun isShelfOpening(from: String?, to: String?): Boolean =
    from == PaperRoutes.SHELVES && (to == PaperRoutes.READER || to == PaperRoutes.CONTENTS)
