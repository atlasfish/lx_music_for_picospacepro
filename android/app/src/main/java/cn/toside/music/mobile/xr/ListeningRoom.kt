package cn.toside.music.mobile.xr

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal enum class Page { NOW, PLAYLISTS, QUEUE, EXPLORE, SETTINGS }
internal val Scene.label get() = when (this) {
    Scene.TRAIN -> wording("黄昏电车", "黃昏電車", "Sunset Rail")
    Scene.HYPER -> wording("超空间", "超空間", "Hyperspace")
    Scene.RAIN -> wording("雨后晴空", "雨後晴空", "After Rain")
}

internal object AudioOptions {
    var spatial by mutableStateOf(true)
    var mix by mutableStateOf(false)
    var words by mutableStateOf(true)
    private var choice by mutableStateOf(SceneChoice())
    val scene get() = choice.initial

    fun read(ctx: Context) {
        RhythmOptions.read(ctx)
        val prefs = ctx.getSharedPreferences("soundstage", Context.MODE_PRIVATE)
        spatial = prefs.getBoolean("deck", true)
        mix = prefs.getBoolean("ambience", false)
        words = prefs.getBoolean("words",true)
        choice = SceneChoice.restore(prefs.getInt("scene", 0), prefs.getInt("pendingScene", -1))
    }
    fun nextScene(ctx: Context) = store(ctx, choice.select(Scene.entries[(scene.ordinal + 1) % Scene.entries.size]))
    fun revealed(ctx: Context, target: Scene) = store(ctx, choice.revealed(target))
    fun failed(ctx: Context, target: Scene) = store(ctx, choice.failed(target))

    private fun store(ctx: Context, next: SceneChoice) {
        if (next == choice) return
        val edit = ctx.getSharedPreferences("soundstage", Context.MODE_PRIVATE).edit()
            .putInt("scene", next.lastGood.ordinal)
        if (next.pending == null) edit.remove("pendingScene")
        else edit.putInt("pendingScene", next.pending.ordinal)
        edit.apply()
        choice = next
    }
    fun save(ctx: Context) {
        ctx.getSharedPreferences("soundstage", Context.MODE_PRIVATE).edit()
            .putBoolean("words",words).putBoolean("deck", spatial).putBoolean("ambience", mix).apply()
    }
}

@Composable internal fun ListeningRoom(modifier: Modifier, canCompact: Boolean, compact: Boolean, resizing: Boolean,
                                       openDeck: () -> Unit, openScene: () -> Unit) {
    var page by remember { mutableStateOf(Page.NOW) }
    var chooser by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(false) }
    val pageState = rememberSaveableStateHolder()
    // null closes the field. An empty string keeps it open with the full list.
    val selected = Listening.archive.selected
    val librarySearch = rememberSaveable(selected) { mutableStateOf<String?>(null) }
    val playlistSearch = rememberSaveable(selected) { mutableStateOf<String?>(null) }
    val queueSearch = rememberSaveable { mutableStateOf<String?>(null) }
    val search = when (page) {
        Page.NOW -> librarySearch
        Page.PLAYLISTS -> playlistSearch
        Page.QUEUE -> queueSearch
        else -> null
    }
    val ui = Listening
    val ready = ui.ready
    val panel = ui.panel
    val full = !ready || ui.overlay
    val secondary = panel.isNotEmpty()
    val inStage = Surround.visible && !Surround.backgrounded
    val deck = ui.deckOpen && !inStage
    val preparing = Surround.preparing || (inStage && (Surround.loading || Surround.actual==null) &&
        !Surround.failure && !Surround.arriving)
    // Restore the full RN host for an incoming permission, dialog or detail screen.
    if (ui.compact && !canCompact) SideEffect { ui.compact = false }
    val roomVisible = !compact && !resizing && !preparing && !inStage && !deck
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val restore = { ui.compact = false }
    val navigator = com.pico.spatial.ui.platform.containers.LocalSpatialNavigator.current
    val ctx = LocalContext.current
    val back = {
        when {
            ui.sheetOpen -> ui.send("dismissSheet")
            volume -> volume = false
            secondary -> ui.open("")
            chooser -> chooser = false
            search?.value != null -> search.value = null
            else -> page = Page.NOW
        }
    }
    val change: (Page) -> Unit = {
        if (secondary) ui.open("")
        page = it
        chooser = false
        volume = false
    }
    val scope = rememberCoroutineScope()
    // The dock belongs to the persistent room. Its own frame clock cannot
    // tell us whether the mixed stage has stopped submitting water and seat
    // meshes. Keep the last picture visible for three stage updates, bounded
    // even when the system stops the surface while Back is being dispatched.
    val stageGate=Surround.exitGate
    val resumed=Surround.resumeCount
    val hidden=Surround.backgrounded
    var exitFailed by remember(stageGate,resumed,hidden) { mutableStateOf(false) }
    var cleanupRetry by remember(stageGate,resumed,hidden) { mutableIntStateOf(0) }

    suspend fun closeStage(gate: StageExitGate, cleanup: Boolean) {
        fun current() = Surround.exitGate===gate && Surround.visible && Surround.resumeCount==resumed &&
            (!cleanup || Surround.backgrounded)
        gate.tryClose(::current, failed={ error ->
            if (Surround.backgrounded==cleanup) {
                exitFailed=true
                if (error==null) android.util.Log.w("LXStage","Timed out closing stage")
                else android.util.Log.w("LXStage","Could not close stage",error)
            }
        }, drain={
            exitFailed=false
            if (!cleanup) {
                Listening.log("stage exit intent from=${Surround.actual ?: "ROOM"} target=${Surround.destination}")
                if (Surround.actual!=null || Surround.arriving) {
                    withTimeoutOrNull(100L) {
                        while (!gate.drained && current() && !Surround.backgrounded) withFrameNanos { }
                    }
                }
            }
        }) {
            if (cleanup) Listening.log("closing hidden stage")
            else Listening.log("stage exit requested frames=${gate.frames}")
            // Back succeeds on STOP. Home already saw STOP and must wait for
            // actual disposal before allowing the next openStage request.
            withTimeoutOrNull(2_000L) {
                navigator.closeStage()
                snapshotFlow { !current() || (!cleanup && Surround.backgrounded) }.first { it }
            } == true
        }
    }
    fun requestExit() {
        val gate=stageGate ?: return
        if (Surround.backgrounded) return
        scope.launch(start=CoroutineStart.UNDISPATCHED) { closeStage(gate,cleanup=false) }
    }
    LaunchedEffect(stageGate,resumed,hidden,cleanupRetry) {
        if (hidden && stageGate!=null) {
            if (cleanupRetry==0) delay(180)
            // An explicit close may still be returning from the SDK.
            if (withTimeoutOrNull(2_100L) { stageGate.awaitDecision { delay(20) } }==null) {
                exitFailed=true
                return@LaunchedEffect
            }
            closeStage(stageGate,cleanup=true)
        }
    }
    LaunchedEffect(deck,ui.enterAfterDeck) {
        if (!deck && ui.enterAfterDeck) {
            ui.enterAfterDeck=false
            if (ready && !full && !Surround.visible) openScene()
        }
    }
    // Back may be pressed while the system is granting the mixed stage.
    // If it was already requested, close it as soon as its container exists.
    LaunchedEffect(Surround.visible,Surround.cancelOnEntry) {
        if (Surround.visible && Surround.cancelOnEntry) {
            Surround.cancelOnEntry=false
            requestExit()
        }
    }
    BackHandler(ui.compact || !roomVisible || ui.sheetOpen || (!full && (page != Page.NOW || secondary || chooser || volume || search?.value != null))) {
        when {
            compact || ui.compact || resizing -> restore()
            inStage -> requestExit()
            Surround.preparing -> Surround.cancelOnEntry=true
            deck -> navigator.closeWindowContainer("Turntable","vinyl")
            else -> back()
        }
    }
    Box(modifier) {
        if (resizing) {
            ResizeProgress(Modifier.align(Alignment.Center))
        } else if (compact) {
            CompactPlayer(Modifier.align(Alignment.Center),restore)
        } else if (ready && preparing) {
            ArrivalSpark(Surround.destination,Modifier.fillMaxSize()) {
                if (inStage) requestExit() else Surround.cancelOnEntry=true
            }
        } else if (ready && inStage && Surround.arriving) {
            Box(Modifier.align(Alignment.BottomStart).padding(start=48.dp,bottom=48.dp)) {
                Action(wording("退出沉浸","退出沉浸","Exit immersion"),Glyph.BACK,
                    bg=RoomTheme.colors.surface.copy(alpha=.72f),action=::requestExit)
            }
        } else if (ready && inStage) {
            // Keep the dock's input
            // surface on the window plane: a second zOffset can leave gaze
            // hover and the Android down event in different coordinate spaces.
            StageDock(Modifier.align(Alignment.BottomCenter).padding(bottom=38.dp),::requestExit)
        } else if (ready && !deck) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                // Native Android content and lifted spatial children can occupy
                // different depth planes. Removing the covered layer prevents both
                // ghost text and hidden controls receiving a pointer event.
                if (full) Spacer(Modifier.height(666.dp))
                else Column(Modifier.fillMaxWidth().height(666.dp).slab(44)) {
                    Row(Modifier.fillMaxWidth().height(108.dp).padding(horizontal=32.dp).lift(10),
                        verticalAlignment = Alignment.CenterVertically) {
                        Mark(Glyph.BRAND,Peach,43)
                        Spacer(Modifier.width(12.dp))
                        Label(wording("洛雪","洛雪","LX"),29,Snow,true)
                        Spacer(Modifier.width(34.dp))
                        if (secondary) {
                            val returnText = wording("返回","返回","Back")
                            Action(returnText,Glyph.BACK,returnText,bg=Frost,action=back)
                            Spacer(Modifier.width(22.dp))
                            Label(when(panel) {
                                "sync" -> wording("远程同步","遠端同步","Sync")
                                "nav_setting" -> wording("全部设置","全部設定","All settings")
                                "nav_love" -> wording("管理歌单","管理歌單","Manage lists")
                                "nav_top" -> wording("排行榜","排行榜","Charts")
                                "nav_search" -> wording("搜索","搜尋","Search")
                                else -> wording("在线歌单","線上歌單","Online playlists")
                            },24,Peach,true)
                        } else {
                            val now = wording("听歌","聽歌","Listen")
                            val discover = wording("发现","發現","Discover")
                            Action(now,text=now,selected=page==Page.NOW) { change(Page.NOW) }
                            Action(wording("我的歌单","我的歌單","My playlists"),Glyph.LIBRARY,wording("歌单","歌單","Playlists"),page==Page.PLAYLISTS) { change(Page.PLAYLISTS) }
                            Action(wording("播放队列","播放佇列","Play queue"),Glyph.QUEUE,wording("队列","佇列","Queue"),page==Page.QUEUE) { change(Page.QUEUE) }
                            Action(discover,Glyph.SEARCH,discover,page==Page.EXPLORE) { change(Page.EXPLORE) }
                        }
                        Spacer(Modifier.weight(1f))
                        AppearanceShortcut()
                        Spacer(Modifier.width(12.dp))
                        Action(wording("打开唱片柜与唱机","開啟唱片櫃與唱機","Open record cabinet and turntable"),
                            Glyph.RECORD,wording("唱机","唱機","Vinyl"),bg=Frost,enabled=!ui.sheetOpen) {
                            ui.cabinetSource = when (page) {
                                Page.QUEUE -> CabinetSource.QUEUE
                                Page.PLAYLISTS -> CabinetSource.PLAYLIST
                                else -> CabinetSource.FAVORITES
                            }
                            openDeck()
                        }
                        Spacer(Modifier.width(12.dp))
                        if (hidden && stageGate!=null) {
                            val label=if (exitFailed) wording("重试退出","重試退出","Retry exit")
                                else wording("退出中","退出中","Exiting")
                            Action(label,text=label,solid=exitFailed,enabled=exitFailed && !ui.sheetOpen) {
                                exitFailed=false
                                cleanupRetry++
                            }
                        } else {
                            Action(wording("进入沉浸","進入沉浸","Enter scene"),Glyph.SPACE,wording("沉浸","沉浸","Scenes"),solid=true,enabled=!ui.sheetOpen,action=openScene)
                        }
                        Spacer(Modifier.width(13.dp))
                        Action(wording("设置","設定","Settings"),Glyph.SETTINGS,selected=page==Page.SETTINGS,enabled=!ui.sheetOpen) { change(Page.SETTINGS) }
                    }
                    Box(Modifier.padding(horizontal=34.dp).fillMaxWidth().height(1.dp).background(Edge))
                    if (!secondary) {
                        val browser = page==Page.PLAYLISTS || page==Page.QUEUE
                        Row(Modifier.fillMaxSize().padding(start=56.dp,end=43.dp,
                            top=if (browser) 16.dp else 34.dp,bottom=if (browser) 16.dp else 32.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            if (page==Page.SETTINGS) {
                                AppearanceSettings(Modifier.width(396.dp).fillMaxHeight().lift(32)) {
                                    Listening.open("nav_setting")
                                }
                            } else if (page==Page.PLAYLISTS) {
                                pageState.SaveableStateProvider("directory") {
                                    PlaylistDirectory(Modifier.width(376.dp).fillMaxHeight().lift(32))
                                }
                            } else Album(Modifier.width(376.dp).lift(32),
                                (page==Page.NOW || page==Page.QUEUE) && !ui.sheetOpen)
                            Spacer(Modifier.width(40.dp))
                            when(page) {
                                Page.NOW -> {
                                    Verses(Modifier.weight(1f).fillMaxHeight().lift(8))
                                    Spacer(Modifier.width(24.dp))
                                    pageState.SaveableStateProvider(page.name) {
                                        Library(Modifier.width(404.dp).fillMaxHeight().lift(16), librarySearch, chooser) { chooser=it }
                                    }
                                }
                                Page.PLAYLISTS,Page.QUEUE -> pageState.SaveableStateProvider(page.name) {
                                    Browser(page, Modifier.weight(1f).fillMaxHeight().lift(16),
                                        if (page == Page.PLAYLISTS) playlistSearch else queueSearch, openDeck)
                                }
                                Page.EXPLORE -> Discover(Modifier.weight(1f).fillMaxHeight().lift(16))
                                Page.SETTINGS -> pageState.SaveableStateProvider(page.name) {
                                    Options(Modifier.weight(1f).fillMaxHeight().lift(16), ctx)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                Transport(Modifier.width(1216.dp).height(108.dp).lift(56),canCompact,
                    onCompact = {
                        focus.clearFocus(force=true)
                        keyboard?.hide()
                        volume=false
                        chooser=false
                        ui.compact=true
                    }) { volume = !volume }
            }
        }
        // RNN owns dialogs, pushed screens and dense panels. Keep the same host
        // attached when hidden so changing containers never recreates the player.
        val reactModifier = when {
            !roomVisible -> Modifier.size(1.dp)
            !ready -> Modifier.fillMaxSize().clip(RoundedCornerShape(44.dp))
            full -> Modifier.fillMaxWidth().height(666.dp).clip(RoundedCornerShape(44.dp)).lift(12)
            secondary -> Modifier.padding(start=SpatialEntry.PANEL_INSET.dp,end=SpatialEntry.PANEL_INSET.dp,top=120.dp).fillMaxWidth()
                .height(SpatialEntry.PANEL_HEIGHT.dp).clip(RoundedCornerShape(24.dp)).lift(12)
            else -> Modifier.size(1.dp)
        }
        ReactPanel(reactModifier, roomVisible && (full || secondary))
        if (ready && roomVisible && full && !ui.sheetOpen && CoverExperiment.enabled) {
            ui.detailArt?.let { DetailStereoArt(it) }
        }
        // Outside the dock so a tucked bar, loading spark or reveal cannot
        // hide a failed Back. Never enqueue this as a home-screen notice.
        if (inStage && exitFailed) {
            Row(Modifier.align(Alignment.TopCenter).padding(top=46.dp).slab(32)
                .padding(horizontal=20.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                Label(wording("未能退出沉浸","未能退出沉浸","Couldn’t exit the scene"),22,Snow,true)
                Spacer(Modifier.width(16.dp))
                val retry=wording("重试退出","重試退出","Retry exit")
                Action(retry,text=retry,solid=true,action=::requestExit)
                Action(wording("关闭提示","關閉提示","Dismiss"),Glyph.BIN) { exitFailed=false }
            }
        }
        if (ready && volume && roomVisible && !ui.sheetOpen) {
            Row(Modifier.align(Alignment.BottomEnd).padding(end=55.dp,bottom=124.dp)
                .width(370.dp).height(84.dp).lift(72).slab(30).padding(horizontal=21.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Mark(Glyph.VOLUME, Peach)
                Spacer(Modifier.width(16.dp))
                Scrubber("volume",ui.player.volume,1.0,Modifier.weight(1f),false) { ui.send("volume",number=it) }
                Spacer(Modifier.width(12.dp))
                Label("${(ui.player.volume*100).toInt()}%",18)
                Action(wording("关闭音量","關閉音量","Close volume control"),Glyph.BIN,side=46) { volume=false }
            }
        }
        val message = ui.notice
        if (message!=null) {
            // Repeated actions restart the timer. A completion replaces any
            // progress notice, even when the two messages span different lines.
            LaunchedEffect(message) {
                delay(if (message.extended) 4800L else 2400L)
                if (ui.notice===message) ui.notice=null
            }
            if (roomVisible) Box(Modifier.align(Alignment.BottomCenter).padding(bottom=153.dp)
                .widthIn(max=880.dp).lift(86).slab(30)
                .semantics { liveRegion=LiveRegionMode.Polite }
                .padding(horizontal=26.dp,vertical=16.dp)) { Label(message.text,20,Peach,lines=4) }
        }
    }
}

@Composable private fun Album(modifier: Modifier, stereo: Boolean) {
    val p = Listening.player
    val archive = Listening.archive
    val preview = archive.firstPlayable
    val current = p.id.isNotEmpty()
    val liked = archive.favorites.any { it.id==p.id }
    val title = if (current) p.title else preview?.title ?: wording("洛雪音乐","洛雪音樂","LX Music")
    val art = if (current) p.cover else preview?.cover.orEmpty()
    val artist = if(current) p.artist else preview?.artist.orEmpty()
    Column(modifier, horizontalAlignment=Alignment.CenterHorizontally) {
        val useStereo=stereo && current && art.isNotBlank() && CoverExperiment.enabled
        val target=if (useStereo) Modifier.size(376.dp) else Modifier.roomHover().clip(RoundedCornerShape(28.dp))
        Box(target.clickable {
            if (current) Listening.send("detail") else preview?.let { Listening.play(it) }
        }) {
            if (useStereo) {
                StereoArtwork(p.id,art,376.dp,376.dp,remember { Modifier.lift(6) }) { Jacket(art,376,title,28) }
            } else Jacket(art,376,title,28)
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(title,30,Snow,true)
                Spacer(Modifier.height(4.dp))
                Label(artist.ifEmpty { wording("未知艺人","未知藝人","Unknown artist") },19,Pearl)
            }
            Action(if(liked) wording("取消收藏","取消收藏","Remove from favorites")
                else wording("收藏曲目","收藏曲目","Add to favorites"),if(liked) Glyph.LOVED else Glyph.HEART,
                selected=liked, bg=Frost,enabled=current||preview!=null) {
                if(current) Listening.send("favorite") else preview?.let { Listening.send("favorite",it.id,it.list) }
            }
        }
    }
}

@Composable private fun Verses(modifier: Modifier) {
    val p=Listening.player
    val lines=Listening.lines
    val active=p.line.coerceIn(-1,lines.lastIndex.coerceAtLeast(-1))
    Column(modifier.padding(top=10.dp,bottom=4.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Mark(if(p.playing) Glyph.WAVE else Glyph.NOTE, Peach,23)
            Spacer(Modifier.width(12.dp))
            Label(when { p.id.isEmpty() -> wording("待播放","待播放","Ready")
                p.status.isNotEmpty() -> p.status
                p.playing -> wording("正在播放","正在播放","Now playing")
                else -> wording("已暂停","已暫停","Paused") },19,Peach,true,Modifier.weight(1f))
            if(p.id.isNotEmpty()) Action(wording("歌曲详情","歌曲詳情","Track details"), Glyph.MORE,side=48) { Listening.send("detail") }
        }
        if (lines.isNotEmpty()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // Give even the first and last lyric enough room to reach the
                // same anchor. Wrapped lines and translations use their measured
                // height. A line taller than the viewport starts at the top.
                val index=active.coerceAtLeast(0)
                val list=key(p.id) { rememberLazyListState(index) }
                val density=LocalDensity.current
                val minRow=24.dp+15.dp*2
                val padding=((maxHeight-minRow)/2).coerceAtLeast(0.dp)
                val minPx=with(density) { minRow.roundToPx() }
                val maxPx=constraints.maxHeight.coerceAtLeast(minPx)
                val estimate=with(density) { (30.dp.toPx()+(p.lyricSize*1.3f).sp.toPx()).toInt() }
                LaunchedEffect(list,index,lines,estimate,maxPx) {
                    fun offset(): Int {
                        val height=list.layoutInfo.visibleItemsInfo.firstOrNull { it.index==index }?.size ?: estimate
                        return (height.coerceIn(minPx,maxPx)-minPx)/2
                    }
                    val start=offset()
                    list.animateScrollToItem(index,start)
                    // A long seek can land outside the previously measured rows.
                    val measured=offset()
                    if (measured!=start) list.animateScrollToItem(index,measured)
                }
                LazyColumn(Modifier.fillMaxSize(),state=list,contentPadding=PaddingValues(vertical=padding)) {
                    itemsIndexed(lines) { i, line ->
                        val now = i == active
                        Row(Modifier.fillMaxWidth().roomHover().clip(RoundedCornerShape(16.dp))
                            .semantics { selected = now }
                            .clickable { Listening.send("seek",p.id,number=line.ms.coerceAtLeast(0) / 1000.0) }
                            .padding(vertical=15.dp),verticalAlignment=Alignment.CenterVertically) {
                            Spacer(Modifier.width(5.dp).height(24.dp)
                                .background(if(now) Peach else Color.Transparent,RoundedCornerShape(3.dp)))
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)) { VerseText(line,p,now,kotlin.math.abs(i-active)<=2) }
                        }
                    }
                }
            }
        } else if (p.id.isBlank()) {
            Spacer(Modifier.weight(1f))
            Label(if (RoomTheme.colors.dark) wording("今晚，从海边出发","今晚，從海邊出發","An evening by the sea")
                else wording("今天，从海边出发","今天，從海邊出發","A day by the sea"),31,Snow,true,lines=2)
            Spacer(Modifier.height(14.dp))
            Label(wording("三首原创器乐，离线即可试听","三首原創器樂，可離線試聽","Three originals, available offline"),20,Pearl,lines=2)
            Spacer(Modifier.height(32.dp))
            Action(wording("播放海岸慢车","播放海岸慢車","Play the first sample"),Glyph.PLAY,
                wording("开始试听","開始試聽","Play sample"),selected=true) {
                Listening.archive.samples.firstOrNull()?.let(Listening::play)
            }
            Spacer(Modifier.weight(1.15f))
        } else {
            Spacer(Modifier.weight(1f))
            Label(wording("暂无歌词","暫無歌詞","No lyrics available"),26,Pearl,true)
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable private fun SearchButton(search: MutableState<String?>) {
    if (search.value == null) {
        Action(wording("在列表中搜索","在列表中搜尋","Search this list"),Glyph.SEARCH,side=50) {
            search.value = ""
        }
    }
}

@Composable private fun TrackSearch(search: MutableState<String?>, playlistNames: Boolean=false) {
    val query = search.value ?: return
    val hint = if(playlistNames) wording("搜索歌单名","搜尋歌單名稱","Find a playlist")
        else wording("歌名、歌手或专辑","歌名、歌手或專輯","Title, artist or album")
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    Row(Modifier.fillMaxWidth().padding(bottom=8.dp).height(52.dp)
        .clip(RoundedCornerShape(20.dp)).background(Frost),verticalAlignment=Alignment.CenterVertically) {
        Action(wording("退出搜索","退出搜尋","Close search"),Glyph.BACK,side=50) { search.value = null }
        BasicTextField(value=query, onValueChange={ search.value = it }, singleLine=true,
            modifier=Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = hint },
            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
            keyboardActions=KeyboardActions(onSearch={ manager.clearFocus() }),
            textStyle=TextStyle(color=Snow,fontSize=(19*RoomTheme.fontScale).sp),cursorBrush=SolidColor(Peach),
            decorationBox={ field ->
                Box(Modifier.fillMaxSize(),contentAlignment=Alignment.CenterStart) {
                    if (query.isEmpty()) Label(hint,19,Pearl)
                    field()
                }
            })
        if (query.isNotEmpty()) {
            Action(wording("清空搜索","清空搜尋","Clear search"),text="×",side=50,textSize=26) {
                search.value = ""
                focus.requestFocus()
            }
        }
    }
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
}

@Composable private fun PlaylistDirectory(modifier: Modifier) {
    val a = Listening.archive
    var filter by rememberSaveable { mutableStateOf("all") }
    val search=rememberSaveable { mutableStateOf<String?>(null) }
    val searching=search.value!=null
    val query=search.value.orEmpty().trim()
    BackHandler(searching) { search.value=null }
    val visible = remember(a.lists,filter,query,searching) {
        // Preserve LX's drag order within the user's lists. Keep the built-ins reachable below.
        val personal = a.lists.filter { it.kind=="created" || it.kind=="saved" }
        val items=if (filter=="all") personal + a.lists.filter {
            it.kind=="default" || it.kind=="samples" || (searching && it.kind=="favorites")
        }
        else personal.filter { it.kind==filter }
        if(query.isBlank()) items else items.filter { it.title.contains(query,ignoreCase=true) }
    }
    Column(modifier.clip(RoundedCornerShape(28.dp)).background(RoomTheme.colors.inset).padding(14.dp)) {
        Row(Modifier.fillMaxWidth().height(60.dp),verticalAlignment=Alignment.CenterVertically) {
            Label(wording("我的歌单","我的歌單","My playlists"),24,Snow,true,Modifier.weight(1f),maxScale=1.12f)
            if(!searching) Action(wording("搜索歌单名","搜尋歌單名稱","Find a playlist"),
                Glyph.SEARCH,side=50) { search.value="" }
            Action(wording("管理歌单","管理歌單","Manage playlists"),text=wording("管理","管理","Manage"),
                bg=Frost,side=50) { Listening.open("nav_love",a.selected) }
        }
        if(searching) {
            TrackSearch(search,playlistNames=true)
            // PICO places its floating keyboard shortcut below the caret.
            // Reserve its full hit area before the first filter button.
            Spacer(Modifier.height(44.dp))
        }
        else a.lists.firstOrNull { it.kind=="favorites" }?.let { PlaylistRow(it,a.selected) }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(Edge))
        Row(Modifier.fillMaxWidth().height(68.dp),horizontalArrangement=Arrangement.SpaceBetween,
            verticalAlignment=Alignment.CenterVertically) {
            for ((kind,label) in listOf("all" to wording("全部","全部","All"),
                "created" to wording("自建","自建","Created"), "saved" to wording("收藏歌单","收藏歌單","Saved"))) {
                Action(label,text=label,selected=filter==kind,side=50,textSize=18) { filter=kind }
            }
        }
        if (visible.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center) {
                Label(if(query.isNotBlank()) wording("没有匹配的歌单","沒有符合的歌單","No matching playlists")
                    else if (filter=="created") wording("在「管理」里新建歌单","在「管理」中新增歌單","Create a playlist in Manage")
                    else wording("在「发现」里收藏在线歌单","在「發現」中收藏線上歌單","Save playlists in Discover"),
                    18,Pearl,lines=2)
            }
        } else key(filter,query) {
            LazyColumn(Modifier.weight(1f)) {
                items(visible,key={ it.id }) { PlaylistRow(it,a.selected) }
            }
        }
    }
}

@Composable private fun PlaylistRow(item: CollectionInfo, selected: String) {
    val active = item.id==selected
    val icon = when (item.kind) {
        "favorites" -> Glyph.LOVED
        "saved" -> Glyph.HEART
        "samples" -> Glyph.RECORD
        "default" -> Glyph.QUEUE
        else -> Glyph.LIBRARY
    }
    Row(Modifier.fillMaxWidth().height(66.dp).roomHover().clip(RoundedCornerShape(16.dp))
        .background(if (active) AccentGlass else Color.Transparent)
        .semantics { this.selected = active }
        .clickable { Listening.send("select",item.id) }.padding(horizontal=12.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Mark(icon,if (active || item.kind=="favorites") Peach else Pearl,23)
        Spacer(Modifier.width(12.dp))
        Label(item.title,20,if (active) Peach else Snow,active,Modifier.weight(1f))
        if (active) Mark(Glyph.CHECK,Peach)
    }
}

@Composable private fun Library(modifier: Modifier, search: MutableState<String?>, chooser: Boolean, choose: (Boolean)->Unit) {
    val a = Listening.archive
    val name = a.lists.find { it.id == a.selected }?.title ?: wording("曲库","曲庫","Library")
    val query = if (chooser) "" else search.value.orEmpty().trim()
    val songs = remember(a.songs,query) { filterTracks(a.songs,query) }
    val listState = key(a.selected) { rememberLazyListState() }
    Column(modifier.clip(RoundedCornerShape(28.dp)).background(RoomTheme.colors.inset).padding(15.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp),verticalAlignment=Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().roomHover().clip(RoundedCornerShape(18.dp))
                .clickable { choose(!chooser) }.padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically) {
                Mark(if (chooser) Glyph.BACK else Glyph.LIBRARY,Peach,24)
                Spacer(Modifier.width(12.dp))
                Label(if (chooser) wording("选择歌单","選擇歌單","Select a playlist") else name,23,Snow,true,Modifier.weight(1f))
                if (!chooser) Mark(Glyph.DROP,Pearl,20)
            }
            if (!chooser) SearchButton(search)
        }
        if (chooser) {
            val ordered=remember(a.lists) { a.lists.sortedBy {
                if(it.kind=="created" || it.kind=="saved") 0 else 1
            } }
            LazyColumn(Modifier.weight(1f)) {
                items(ordered, key={ it.id }) { item ->
                    Row(Modifier.fillMaxWidth().height(69.dp).roomHover().clip(RoundedCornerShape(16.dp))
                        .background(if (item.id==a.selected) AccentGlass else Color.Transparent)
                        .clickable { Listening.send("select",item.id);choose(false) }.padding(horizontal=13.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        Label(item.title,20,Snow,false,Modifier.weight(1f))
                        if (item.id==a.selected) Mark(Glyph.CHECK,Peach)
                    }
                }
            }
        } else {
            TrackSearch(search)
            // Leave the floating PICO input-method button clear of the first
            // jacket. The 345dp slot still fits three full results, four at rest.
            if (search.value!=null) Spacer(Modifier.height(29.dp))
            val state = if (query.isEmpty()) listState else key(a.selected,query) { rememberLazyListState() }
            Tracks(songs, Modifier.weight(1f),compact=true,filtered=query.isNotEmpty(),state=state)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=9.dp),verticalAlignment=Alignment.CenterVertically) {
            val count=if(chooser) {
                val n=a.lists.size
                wording("共 ${n} 个歌单","共 ${n} 個歌單",if(n==1) "1 playlist" else "$n playlists")
            } else trackCount(songs.size, query.isEmpty())
            Label(count,17,Dim,modifier=Modifier.weight(1f))
            val manage = wording("管理歌单","管理歌單","Manage lists")
            Action(manage,text=manage,bg=Frost,side=52) { Listening.open("nav_love",a.selected) }
        }
    }
}

private fun trackCount(count: Int, total: Boolean = false): String {
    val label = if (total) "共 $count 首" else "$count 首"
    return wording(label, label, if (count == 1) "1 track" else "$count tracks")
}

@Composable private fun Tracks(tracks: List<Song>,modifier: Modifier,compact: Boolean=false,
                              favorite: Boolean=false, queue: Boolean=false, history: Boolean=false,
                              filtered: Boolean=false,
                              state: LazyListState=rememberLazyListState()) {
    val p = Listening.player
    if (tracks.isEmpty()) {
        Box(modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
            Label(when {
                filtered -> wording("没有匹配的歌曲","沒有符合的歌曲","No matching tracks")
                history -> wording("随机播放后，这里会显示已听曲目","隨機播放後，這裡會顯示已聽曲目","Shuffle history will appear here")
                queue -> wording("队列为空，点曲目旁的加号加入","佇列空白，點曲目旁的加號加入","Tap + next to a track to add it to the queue")
                favorite -> wording("点封面下方的爱心收藏歌曲","點封面下方的愛心收藏歌曲","Tap the heart below the cover to save a favorite")
                else -> wording("歌单暂无曲目","歌單暫無曲目","This playlist is empty")
            },20,Pearl,lines=2)
        }
        return
    }
    LazyColumn(modifier.fillMaxWidth(),state=state,verticalArrangement=Arrangement.spacedBy(5.dp)) {
        itemsIndexed(tracks,key={ i,s-> "${s.list}:${s.id}:${s.later}:$i" }) { _,s ->
            val focus = p.id==s.id && s.later<0
            Row(Modifier.height(if(compact) 82.dp else 88.dp).fillMaxWidth().roomHover().clip(RoundedCornerShape(18.dp))
                .background(if(focus) AccentGlass else Color.Transparent)
                .clickable {
                    if (history) Listening.send("replay",s.id,s.list) else Listening.play(s)
                }.padding(horizontal=10.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Jacket(s.cover,58,s.title,11)
                Spacer(Modifier.width(15.dp))
                Column(Modifier.weight(1f).padding(end=12.dp)) {
                    Label(s.title,21,if(focus) Peach else Snow,true)
                    Spacer(Modifier.height(4.dp))
                    Label(if (s.later>=0) wording("稍后播放","稍後播放","Up next")+"  ·  "+s.artist else s.artist.ifBlank { s.album },16,Pearl)
                }
                if(!compact) {
                    Label(s.length,17,Pearl,modifier=Modifier.width(86.dp))
                    if (favorite) Action(wording("取消收藏","取消收藏","Remove from favorites"),Glyph.LOVED,selected=true) { Listening.send("favorite",s.id,s.list) }
                    Spacer(Modifier.width(10.dp))
                }
                if(s.later>=0) {
                    fun move(cmd: String) = Listening.send(cmd,s.id,s.list,s.later.toDouble())
                    if (s.later>0) Action(wording("移到最前","移到最前","Play next"), Glyph.NEXT,side=52) { move("firstLater") }
                    else Spacer(Modifier.width(52.dp))
                    Action(wording("上移","上移","Move up"),text="↑",side=52,textSize=24,enabled=s.later>0) { move("raiseLater") }
                    Action(wording("下移","下移","Move down"),text="↓",side=52,textSize=24,
                        enabled=Listening.archive.queue.getOrNull(s.later+1)?.later == s.later+1) { move("lowerLater") }
                    Action(wording("移出稍后播放","移出稍後播放","Remove from queue"),Glyph.BIN) { move("removeLater") }
                } else if (!history) {
                    if (!compact) Action(wording("下一首播放","下一首播放","Play next"),Glyph.NEXT) {
                        Listening.send("nextUp",s.id,s.list)
                    }
                    Action(wording("加入稍后播放","加入稍後播放","Add to queue"),Glyph.PLUS) { Listening.send("later",s.id,s.list) }
                }
            }
        }
    }
}

@Composable private fun Browser(page: Page, modifier: Modifier, search: MutableState<String?>, openDeck: ()->Unit) {
    val playlists = page==Page.PLAYLISTS
    val a=Listening.archive
    val current = if (playlists) a.lists.find { it.id == a.selected } else null
    val love = current?.kind == "favorites"
    var alternate by rememberSaveable { mutableStateOf(false) }
    val history = !playlists && alternate
    val gallery = playlists && alternate
    val source = when { playlists -> a.songs; history -> a.history; else -> a.queue }
    val query = search.value.orEmpty().trim()
    val songs = remember(source,query) { filterTracks(source,query) }
    // Keep the original positions while searching. Each new query starts at the first result.
    val listState = key(current?.id) { rememberLazyListState() }
    val historyState = rememberLazyListState()
    val coverState = key(current?.id) { rememberLazyGridState() }
    val grid = if (query.isEmpty()) coverState else key(query) { rememberLazyGridState() }
    val currentList = when {
        query.isNotEmpty() -> key(query,history) { rememberLazyListState() }
        history -> historyState
        else -> listState
    }
    val scope = rememberCoroutineScope()
    val now = Listening.player.id
    val at = remember(songs, now) { songs.indexOfFirst { it.id == now && it.later<0 } }
    // Five complete rows at rest. While typing, reserve one 93dp stride
    // for the field and PICO's keyboard affordance below the caret.
    val content = if (gallery && search.value==null) modifier.padding(top=18.dp,bottom=16.dp) else modifier
    Column(content) {
        Row(Modifier.fillMaxWidth().height(if (gallery) 72.dp else 64.dp),verticalAlignment=Alignment.CenterVertically) {
            val title = if (playlists) current?.title ?: wording("歌单","歌單","Playlists")
                else wording("播放队列","播放佇列","Play queue")
            Label(title,29,Snow,true,Modifier.weight(1f),maxScale=1.12f)
            Spacer(Modifier.width(18.dp))
            Label(trackCount(songs.size),19,Pearl,maxScale=1.12f)
            SearchButton(search)
            if (at >= 0) {
                val locate = wording("定位","定位","Locate")
                Action(locate,Glyph.WAVE,locate,side=50) {
                    scope.launch { if (gallery) grid.scrollToItem(at) else currentList.scrollToItem(at) }
                }
            }
            val switch = when {
                gallery || history -> wording("列表","列表","List")
                playlists -> wording("封面","封面","Covers")
                else -> wording("随机历史","隨機歷史","Shuffle history")
            }
            Action(switch,if (alternate) Glyph.QUEUE else if (playlists) Glyph.LIBRARY else Glyph.SHUFFLE,
                switch,bg=Frost,side=50) { alternate = !alternate }
            if(love) Action(wording("打开唱机","開啟唱機","Open turntable"), Glyph.RECORD,
                wording("用唱机播放","用唱機播放","Play on vinyl"), selected=true, action=openDeck)
        }
        TrackSearch(search)
        if (search.value!=null) Spacer(Modifier.height(33.dp))
        if (gallery && songs.isNotEmpty()) {
            LazyVerticalGrid(GridCells.Fixed(4),state=grid,modifier=Modifier.weight(1f),
                horizontalArrangement=Arrangement.spacedBy(12.dp), verticalArrangement=Arrangement.spacedBy(16.dp)) {
                gridItems(songs, key={ i, s -> "${s.id}:$i" }) { _,song ->
                    Column(Modifier.roomHover(1.025f).clip(RoundedCornerShape(20.dp))
                        .background(if (song.id==now) AccentGlass else Frost)
                        .clickable { Listening.play(song) }.padding(12.dp),
                        horizontalAlignment=Alignment.CenterHorizontally) {
                        Jacket(song.cover,154,song.title,13)
                        Spacer(Modifier.height(9.dp))
                        Label(song.title,20,if (song.id==now) Peach else Snow,true)
                        Label(song.artist.ifEmpty { song.album },16,Pearl)
                    }
                }
            }
        } else Tracks(songs,Modifier.weight(1f),favorite=love,queue=!playlists,history=history,
            filtered=query.isNotEmpty(),state=currentList)
    }
}

@Composable internal fun MenuRow(title: String, caption: String, icon: Glyph, tail: String = "",
                                 height: Int = 86, action: ()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=height.dp).roomHover().clip(RoundedCornerShape(19.dp))
        .background(Frost).clickable(onClick=action).padding(horizontal=22.dp),verticalAlignment=Alignment.CenterVertically) {
        Mark(icon,Peach,26)
        Spacer(Modifier.width(19.dp))
        Column(Modifier.weight(1f)) {
            Label(title,21,Snow,true)
            if (caption.isNotBlank()) Label(caption,17,Pearl,
                maxScale=if (icon==Glyph.SETTINGS) 1.1f else 1.3f)
        }
        if (tail.isNotBlank()) Label(tail,20,Peach,true)
    }
}

@Composable private fun Discover(modifier: Modifier) {
    Column(modifier,verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Label(wording("发现音乐","發現音樂","Discover music"),28,Snow,true)
        MenuRow(wording("搜索","搜尋","Search"),wording("单曲、歌单与来源筛选","單曲、歌單與來源篩選","Songs, playlists and sources"),Glyph.SEARCH) { Listening.open("nav_search") }
        MenuRow(wording("在线歌单","線上歌單","Online playlists"),wording("分类、热门与分享链接","分類、熱門與分享連結","Categories, trends and shared links"),Glyph.LIBRARY) { Listening.open("nav_songlist") }
        MenuRow(wording("排行榜","排行榜","Charts"),wording("切换平台与榜单","切換平台與榜單","Browse by source and chart"),Glyph.WAVE) { Listening.open("nav_top") }
        MenuRow(wording("管理歌单","管理歌單","Manage lists"),wording("本地文件、导入导出与歌曲编辑","本機檔案、匯入匯出與歌曲編輯","Local files, import, export and editing"),Glyph.NOTE) { Listening.open("nav_love") }
    }
}

@Composable private fun Options(modifier: Modifier, ctx: Context) {
    val a=AudioOptions
    val sync=Listening.sync
    val on = wording("开启","開啟","On")
    val off = wording("关闭","關閉","Off")
    // Six rows fit the standard window. Large type can still scroll.
    val rowHeight=68
    Column(modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(7.dp)) {
        Label(wording("声音与场景","聲音與場景","Sound and scenes"),28,Snow,true)
        MenuRow(wording("唱机空间音频","唱機空間音訊","Spatial turntable audio"),
            wording("跟随唱机与听者的相对位置","隨唱機與聽者的相對位置變化","Follow the position of the turntable"),
            Glyph.RECORD,if(a.spatial) on else off,rowHeight) {
            a.spatial=!a.spatial; a.save(ctx)
        }
        CoverExperimentSetting(ctx,rowHeight)
        MenuRow(wording("场景混音","場景混音","Scene ambience"),
            wording("给沉浸场景加入轻柔的环境声","為沉浸場景加入輕柔的環境聲","Blend a quiet background into the music"),
            Glyph.VOLUME,if(a.mix) on else off,rowHeight) {
            a.mix=!a.mix; a.save(ctx)
        }
        RhythmSetting(rowHeight)
        MenuRow(wording("沉浸场景","沉浸場景","Immersive scene"),wording("点此切换初始场景","點此切換初始場景","Choose the initial scene"),Glyph.SPACE,a.scene.label,rowHeight) {
            a.nextScene(ctx)
        }
        MenuRow(wording("远程同步","遠端同步","Sync"),
            wording("同步服务、授权与连接历史","同步服務、授權與連線記錄","Server, permissions and history"),Glyph.SYNC,when {
            sync.online -> wording("已连接","已連線","Online")
            sync.enabled -> wording("未连接","未連線","Offline")
            else -> wording("未开启","未開啟","Off")
        },rowHeight) { Listening.open("sync") }
    }
}

@Composable internal fun RowScope.PlaybackButtons(p: Playing) {
    val has = p.id.isNotEmpty()
    Action(wording("上一首","上一首","Previous"),Glyph.PREV,side=62,mark=27,enabled=has) { Listening.send("prev") }
    Spacer(Modifier.width(8.dp))
    Action(if(p.playing) wording("暂停","暫停","Pause") else wording("播放","播放","Play"),if(p.playing) Glyph.PAUSE else Glyph.PLAY,
        solid=true,side=72,mark=33) { Listening.send("toggle", list=Listening.archive.selected) }
    Spacer(Modifier.width(8.dp))
    Action(wording("下一首","下一首","Next"),Glyph.NEXT,side=62,mark=27,enabled=has) { Listening.send("next") }
}

@Composable internal fun Transport(modifier: Modifier, canCompact: Boolean,
                                   onCompact: () -> Unit, volume: ()->Unit) {
    val p = Listening.player
    val mode = when (p.mode) {
        "random" -> Glyph.SHUFFLE to wording("随机播放","隨機播放","Shuffle")
        "singleLoop" -> Glyph.ONE to wording("单曲循环","單曲循環","Repeat track")
        "list" -> Glyph.ORDER to wording("顺序播放","依序播放","Play in order")
        "none" -> Glyph.BIN to wording("播完停止","播完停止","Stop after track")
        else -> Glyph.LOOP to wording("列表循环","清單循環","Repeat playlist")
    }
    Row(modifier.slab(54, RoomTheme.colors.transport)
        .padding(horizontal=26.dp),verticalAlignment=Alignment.CenterVertically) {
        Action(mode.second,mode.first) { Listening.send("mode") }
        Spacer(Modifier.width(14.dp))
        PlaybackButtons(p)
        Spacer(Modifier.width(25.dp))
        Scrubber(p.id,p.time,p.duration,Modifier.weight(1f)) { Listening.send("seek",p.id,number=it) }
        Spacer(Modifier.width(16.dp))
        Action(wording("播放速度","播放速度","Playback speed"),text="${p.rate}×",bg=Frost,side=52) {
            val rates=listOf(.75,1.0,1.25,1.5,2.0)
            Listening.send("rate",number=rates[(rates.indexOf(p.rate)+1)%rates.size])
        }
        Spacer(Modifier.width(14.dp))
        Action(wording("音量","音量","Volume"),Glyph.VOLUME,action=volume)
        Spacer(Modifier.width(10.dp))
        Action(wording("极简模式","極簡模式","Compact player"),Glyph.COMPACT,
            text=wording("极简","極簡","Mini"),bg=Frost,enabled=canCompact,action=onCompact)
    }
}
