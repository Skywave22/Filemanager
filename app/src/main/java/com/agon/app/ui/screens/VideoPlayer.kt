package com.agon.app.ui.screens

import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.ui.theme.Ink
import com.agon.app.ui.theme.Lime
import com.agon.app.viewmodel.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val theatre=Color(0xFF101113)
private val quiet=Color(0xFFACAFB3)

/** One decoder session survives the switch between the dock and the expanded player. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun VideoPlayer(vm:ValeModel, queue:VideoQueue, modifier:Modifier=Modifier) {
    val context=LocalContext.current.applicationContext
    val activity=LocalActivity.current
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val video=queue.item
    val audio=video.audio
    val album by produceState<Pair<android.graphics.Bitmap?,String?>?>(null,video) {
        value=null
        if(audio) value=withContext(Dispatchers.IO) {
            runCatching {
                val reader=MediaMetadataRetriever()
                try {
                    if(video.file!=null) reader.setDataSource(video.file.path) else reader.setDataSource(context,video.uri)
                    val artist=reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    val art=reader.embeddedPicture?.takeIf {it.size<=5*MIB}?.let {bytes-> Pictures.open(video.file ?: context.cacheDir,bytes)}
                    art to artist
                } finally {reader.release()}
            }.getOrNull()
        }
    }
    var duration by remember {mutableLongStateOf(video.duration)}
    var position by remember {mutableLongStateOf(queue.position)}
    var playing by remember {mutableStateOf(false)}
    var waiting by remember {mutableStateOf(true)}
    var ended by remember {mutableStateOf(false)}
    var seekable by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf<String?>(null)}
    var ratio by remember {mutableFloatStateOf(16f/9)}
    var speed by remember {mutableFloatStateOf(queue.speed)}
    var muted by remember {mutableStateOf(queue.muted)}
    var loop by remember {mutableStateOf(queue.loop)}
    var controls by remember {mutableStateOf(true)}
    var scrubbing by remember {mutableStateOf<Long?>(null)}
    var caption by remember {mutableStateOf("")}
    var tracks by remember {mutableStateOf(Tracks.EMPTY)}
    var menu by remember {mutableIntStateOf(0)}
    var touch by remember {mutableIntStateOf(0)}
    var alternateIndex by remember {mutableIntStateOf(-1)}
    var prepared by remember {mutableStateOf(false)}
    // Gesture HUD: which axis is being dragged and by how much.
    var gesturing by remember {mutableStateOf(0) }   // 0 none, 1 volume, 2 seek
    var gestureValue by remember {mutableFloatStateOf(0f) }
    var seekPreview by remember {mutableLongStateOf(-1L) }
    var autoHide by remember {mutableStateOf(true) }
    var showQuality by remember {mutableIntStateOf(0) }
    val engine=remember(queue) {
        runCatching {
            ExoPlayer.Builder(context,DefaultRenderersFactory(context).setEnableDecoderFallback(true))
                .setAudioAttributes(AudioAttributes.DEFAULT,true).setHandleAudioBecomingNoisy(true)
                .setSeekBackIncrementMs(10000).setSeekForwardIncrementMs(10000).build()
        }.getOrNull()
    }
    // Some devices supply additional container readers through the Android media framework.
    val alternate=if(alternateIndex==queue.index) remember(video) {runCatching {MediaPlayer()}.getOrNull()} else null
    fun fallback() {
        if (alternateIndex==queue.index) return
        alternateIndex=queue.index;waiting=true;playing=false;prepared=false;seekable=false
        tracks=Tracks.EMPTY;caption="";engine?.pause();engine?.stop()
    }
    fun jump(to:Long) {
        if(!seekable || duration<=0L) return
        position=to.coerceIn(0L,duration)
        if(alternate!=null) {if(prepared) runCatching {alternate.seekTo(position.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())}}
        else engine?.seekTo(position)
        touch++
    }
    fun applyVolume(value: Float) {
        val v = value.coerceIn(0f, 1f)
        queue.volume = v
        if (v > 0f && muted) muted = false
        queue.muted = v == 0f
        if (alternate != null && prepared) alternate.setVolume(v, v) else engine?.volume = v
        touch++
    }
    fun switch(index:Int) {
        if(index !in queue.clips.indices) return
        queue.position=0L;queue.autoplay=true;queue.index=index;touch++
    }
    fun toggle() {
        if (alternate!=null) {
            if (!prepared) return
            try {
                if(playing) {alternate.pause();playing=false}
                else {if(ended) jump(0);alternate.start();playing=true;ended=false}
            } catch (_:IllegalStateException) {playing=false;error="Unable to resume playback."}
        } else if (engine!=null) {
            if(ended) { engine.seekTo(0); engine.play() }
            else if (engine.playWhenReady) engine.pause() else engine.play()
        }
        touch++
    }
    DisposableEffect(engine,lifecycle) {
        val listener=object:Player.Listener {
            override fun onEvents(player:Player,events:Player.Events) {
                if(alternateIndex>=0) return
                playing=player.playWhenReady && player.playbackState!=Player.STATE_ENDED && player.playerError==null
                waiting=player.playbackState==Player.STATE_BUFFERING
                seekable=player.isCurrentMediaItemSeekable
                if(player.duration>0L) duration=player.duration
                position=player.currentPosition.coerceAtLeast(0L)
            }
            override fun onPlaybackStateChanged(state:Int) {
                if(alternateIndex>=0) return
                ended=state==Player.STATE_ENDED
                if(ended) {
                    controls=true
                    if(!loop && queue.index<queue.clips.lastIndex) switch(queue.index+1)
                }
            }
            override fun onVideoSizeChanged(size:VideoSize) {
                if(size.width>0 && size.height>0) ratio=(size.width*size.pixelWidthHeightRatio/size.height).coerceIn(.08f,10f)
            }
            override fun onTracksChanged(value:Tracks) {
                if(alternateIndex>=0) return
                tracks=value
                if(value.containsType(C.TRACK_TYPE_VIDEO) && !value.isTypeSupported(C.TRACK_TYPE_VIDEO,true)) fallback()
            }
            override fun onCues(group:CueGroup) {caption=group.cues.mapNotNull {it.text}.joinToString("\n")}
            override fun onPlayerError(e:PlaybackException) {
                if(alternateIndex>=0) return
                if(e.errorCode!=PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND && e.errorCode!=PlaybackException.ERROR_CODE_IO_NO_PERMISSION) {
                    fallback();return
                }
                error="This media file is unavailable. Check file access."
                waiting=false; playing=false; controls=true
            }
        }
        engine?.addListener(listener)
        val observer=LifecycleEventObserver { _,event ->
            if (event==Lifecycle.Event.ON_PAUSE && engine!=null && alternateIndex<0) {
                queue.position=engine.currentPosition.coerceAtLeast(0L)
                queue.autoplay=engine.playWhenReady && !ended
                engine.pause()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (engine!=null) {
                if(alternateIndex<0) {
                    queue.position=engine.currentPosition.coerceAtLeast(0L)
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) queue.autoplay=engine.playWhenReady
                }
                engine.removeListener(listener);engine.release()
            }
        }
    }
    DisposableEffect(alternate,video,lifecycle) {
        fun failed() {
            prepared=false;playing=false;waiting=false;seekable=false;controls=true
            error="This file may be damaged or use an unsupported codec."
        }
        val observer=LifecycleEventObserver {_,event ->
            if(alternate!=null && event==Lifecycle.Event.ON_PAUSE && prepared) {
                queue.autoplay=playing; queue.position=position
                if (playing) runCatching { alternate.pause() }
                playing=false
            }
        }
        if(alternate!=null) {
            lifecycle.addObserver(observer)
            try {
                alternate.setOnErrorListener {_,_,_->failed();true}
                alternate.setOnPreparedListener { mp ->
                    duration=mp.duration.toLong().coerceAtLeast(0L);seekable=duration>0
                    prepared=true; waiting=false;ended=false
                    mp.isLooping=loop
                    val volume=if(muted) 0f else 1f; mp.setVolume(volume,volume)
                    if (queue.position>0 && seekable) mp.seekTo(queue.position.toInt())
                    if (queue.autoplay && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        runCatching {mp.start();playing=true}.onFailure {failed()}
                    }
                }
                alternate.setOnVideoSizeChangedListener {_,w,h-> if(w>0 && h>0) ratio=w.toFloat()/h}
                alternate.setOnCompletionListener {
                    ended=true;playing=false;controls=true;position=duration
                    if(!loop && queue.index<queue.clips.lastIndex) switch(queue.index+1)
                }
                alternate.setAudioAttributes(android.media.AudioAttributes.Builder().setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA).build())
                alternate.setDataSource(context,video.uri)
                alternate.prepareAsync()
            } catch (_:Exception) {failed()}
        } else if(alternateIndex==queue.index) failed()
        onDispose {
            lifecycle.removeObserver(observer)
            alternate?.setOnPreparedListener(null); alternate?.setOnErrorListener(null)
            alternate?.setOnCompletionListener(null); alternate?.setOnVideoSizeChangedListener(null)
            alternate?.release()
        }
    }
    LaunchedEffect(video,queue.index,engine) {
        alternateIndex=-1;prepared=false
        caption="";tracks=Tracks.EMPTY;duration=video.duration;position=queue.position
        waiting=true;ended=false;controls=true;error=null;ratio=16f/9;scrubbing=null
        if(engine==null) {fallback();return@LaunchedEffect}
        try {
            engine.setMediaItem(MediaItem.fromUri(video.uri),queue.position)
            engine.volume=if(muted) 0f else queue.volume
            engine.repeatMode=if(loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            engine.setPlaybackSpeed(speed)
            engine.prepare();engine.playWhenReady=queue.autoplay && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        } catch (_:Exception) {fallback()}
    }
    LaunchedEffect(alternate,playing,speed) {
        if(alternate!=null && prepared && playing) runCatching {
            alternate.playbackParams=alternate.playbackParams.setSpeed(speed)
        }.onFailure { queue.speed=1f;speed=1f }
    }
    LaunchedEffect(engine,alternate,playing,video) {
        if(playing) while(true) {
            position=if (alternate!=null && prepared) runCatching {alternate.currentPosition.toLong()}.getOrDefault(position)
                else engine?.currentPosition?.coerceAtLeast(0L) ?: 0L
            queue.position=position
            if (duration<=0L && engine!=null && engine.duration>0L) duration=engine.duration
            delay(if(queue.mini) 650L else 260L)
        }
    }
    DisposableEffect(activity,queue.fullscreen,queue.mini) {
        val win=activity?.window
        val bars=win?.let {WindowCompat.getInsetsController(it,it.decorView)}
        val immersed=queue.fullscreen && !queue.mini
        if (immersed) {
            bars?.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {if(immersed) bars?.show(WindowInsetsCompat.Type.systemBars())}
    }
    if (queue.mini) {
        Row(modifier.widthIn(max=680.dp).fillMaxWidth().height(82.dp).padding(horizontal=12.dp,vertical=5.dp)
            .clip(RoundedCornerShape(17.dp)).background(Color(0xFF272A2C)).clickable {queue.mini=false;controls=true}.padding(start=9.dp,end=3.dp),
            verticalAlignment=Alignment.CenterVertically) {
            if(audio) AudioCover(album?.first,Modifier.size(51.dp))
            else VideoFrame(engine,alternate,ratio,playing,Modifier.width(82.dp).height(51.dp).clip(RoundedCornerShape(10.dp)))
            Column(Modifier.weight(1f).padding(horizontal=11.dp)) {
                Text(video.node.name,style=fonts.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis,color=Color.White)
                Text(if (error!=null) "Playback error" else "${playTime(position)} / ${playTime(duration)}",style=fonts.labelSmall,color=quiet)
                if(duration>0) LinearProgressIndicator({(position.toFloat()/duration).coerceIn(0f,1f)},Modifier.fillMaxWidth().padding(top=5.dp).height(2.dp),color=Lime,trackColor=Color.DarkGray)
            }
            if(error==null) Tool(if(playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,if(playing) "Pause" else "Play",Lime,::toggle)
            Tool(Icons.Outlined.Close,if(audio) "Close audio" else "Close video",Color.White,vm::closeVideo)
        }
        return
    }
    BoxWithConstraints(modifier.fillMaxSize().background(theatre)) {
        val immersive=queue.fullscreen || maxWidth>maxHeight
        LaunchedEffect(playing,immersive,touch,menu,scrubbing!=null,waiting) {
            if (playing && !audio && immersive && !waiting && menu==0 && scrubbing==null) {delay(3200);controls=false}
        }
        val controlsHeight=minOf(maxHeight*.50f,310.dp)
        val frame=if (immersive) Modifier.fillMaxSize() else Modifier.fillMaxSize().padding(bottom=controlsHeight).align(Alignment.TopCenter)
        Box(frame
            // Dual-axis gesture surface: vertical swipes change volume, horizontal
            // swipes scrub, taps toggle the chrome, double-taps skip 10 s per side.
            // Each gesture locks to one axis so a sloppy diagonal never does both.
            .pointerInput(video,seekable,duration) {
                var locked=0            // 0 undecided, 1 volume, 2 seek
                var startY=0f
                var startX=0f
                var baseVolume=0f
                var baseSeek=0L
                val threshold=24.dp.toPx()
                detectDragGestures(
                    onDragStart={ offset ->
                        locked=0; startY=offset.y; startX=offset.x
                        baseVolume=if(muted) 0f else queue.volume
                        baseSeek=scrubbing ?: position
                    },
                    onDrag={ change, dragAmount ->
                        if (error!=null) return@detectDragGestures
                        if (locked==0 && (kotlin.math.abs(dragAmount.y)>0f || kotlin.math.abs(dragAmount.x)>0f)) {
                            val dy=change.position.y-startY
                            val dx=change.position.x-startX
                            if (kotlin.math.abs(dy)>threshold || kotlin.math.abs(dx)>threshold) {
                                locked=if (kotlin.math.abs(dy)>=kotlin.math.abs(dx)) 1 else 2
                                gesturing=locked
                                controls=true;touch++
                            }
                        }
                        when (locked) {
                            1 -> {
                                // Full height of the surface maps to the whole 0..1 range.
                                val delta=(change.position.y-startY)/size.height.toFloat()
                                gestureValue=(baseVolume-delta).coerceIn(0f,1f)
                                applyVolume(gestureValue)
                            }
                            2 -> {
                                if (!seekable || duration<=0) return@detectDragGestures
                                val delta=(change.position.x-startX)/size.width.toFloat()
                                val target=(baseSeek+(delta*duration).toLong()).coerceIn(0L,duration)
                                seekPreview=target
                            }
                        }
                        change.consume()
                    },
                    onDragEnd={
                        if (locked==2 && seekPreview>=0) jump(seekPreview)
                        locked=0;gesturing=0;seekPreview=-1L
                    },
                    onDragCancel={ locked=0;gesturing=0;seekPreview=-1L }
                )
            }
            .pointerInput(video) {
                detectTapGestures(
                    onTap={if(audio) toggle() else controls=!controls;touch++},
                    onDoubleTap={point-> jump((scrubbing ?: position)+if(point.x<size.width/2) -10000L else 10000L);controls=true}
                )
            },contentAlignment=Alignment.Center) {
            if (audio && error==null) AudioCover(album?.first,Modifier.padding(top=if(immersive) 48.dp else 68.dp,bottom=if(immersive) 120.dp else 12.dp).size(265.dp))
            else if(!audio) VideoFrame(engine,alternate,ratio,playing,Modifier.fillMaxSize())
            if (caption.isNotBlank()) Text(caption,Modifier.align(Alignment.BottomCenter).padding(start=30.dp,end=30.dp,bottom=if(immersive && controls) 122.dp else 18.dp)
                .background(Color.Black.copy(.64f)).padding(6.dp),color=Color.White,textAlign=TextAlign.Center,style=fonts.titleMedium)
            if (error!=null) Column(Modifier.padding(23.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Text(error.orEmpty(),style=fonts.bodyMedium,color=Color.White,textAlign=TextAlign.Center)
                Row { TextButton({vm.play(queue.clips,queue.index)}) { Text("Retry",color=Lime) }
                    TextButton({vm.shareMovies(listOf(video),true)}) {Text("Open with",color=Lime)} }
            } else if(waiting) CircularProgressIndicator(Modifier.size(32.dp),color=Lime,strokeWidth=3.dp)
            // Gesture HUD — appears only while a swipe is active.
            if (gesturing==1) {
                Row(Modifier.align(Alignment.Center).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(.62f)).padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(if(muted || gestureValue==0f) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,null,Modifier.size(20.dp),Color.White)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.width(120.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(.28f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(gestureValue).background(Lime))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text("${(gestureValue*100).toInt()}%",style=fonts.labelSmall,color=Color.White)
                }
            } else if (gesturing==2 && seekPreview>=0) {
                Column(Modifier.align(Alignment.Center).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(.62f)).padding(horizontal=18.dp,vertical=12.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Text(playTime(seekPreview),style=fonts.headlineSmall,color=Color.White)
                    Text("of ${playTime(duration)}",style=fonts.labelSmall,color=quiet)
                }
            }
        }
        AnimatedVisibility(visible=!immersive || controls || !playing,enter=fadeIn(),exit=fadeOut(),modifier=Modifier.align(Alignment.TopCenter)) {
            Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(.80f),Color.Transparent))).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top+WindowInsetsSides.Horizontal)).padding(horizontal=6.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
                Tool(Icons.Outlined.KeyboardArrowDown,if(audio) "Minimize audio" else "Minimize video",Color.White) {queue.fullscreen=false;queue.mini=true}
                Text(if(immersive) video.node.name else "Now playing",Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,color=Color.White,style=fonts.titleMedium)
                Tool(Icons.Outlined.Share,if(audio) "Share audio" else "Share video",Color.White) {vm.shareMovies(listOf(video))}
                Tool(Icons.Outlined.Close,if(audio) "Close audio" else "Close video",Color.White,vm::closeVideo)
            }
        }
        AnimatedVisibility(visible=!immersive || controls || !playing,enter=fadeIn(),exit=fadeOut(), modifier=Modifier.align(Alignment.BottomCenter)) {
            val bg=if (immersive) Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(.8f))) else Brush.verticalGradient(listOf(theatre,theatre))
            Column(Modifier.fillMaxWidth().background(bg).then(if(!immersive) Modifier.height(controlsHeight) else Modifier.heightIn(max=maxHeight*.68f))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal+WindowInsetsSides.Bottom)).padding(horizontal=if (immersive) 18.dp else 24.dp)
                .verticalScroll(rememberScrollState()).padding(vertical=if (immersive) 0.dp else 12.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                if(!immersive) {
                    Text(video.node.name,style=fonts.headlineSmall,maxLines=1,overflow=TextOverflow.Ellipsis,color=Color.White)
                    Text(listOfNotNull(album?.second,video.node.ext.uppercase().ifBlank {null},sizeText(video.node.bytes).takeIf {video.node.bytes>=0},"${queue.index+1} of ${queue.clips.size}".takeIf {queue.clips.size>1}).joinToString("   ·   "),
                        Modifier.padding(top=6.dp,bottom=9.dp),style=fonts.bodySmall,color=quiet)
                }
                if(immersive) Spacer(Modifier.height(18.dp))
                val current=scrubbing ?: position
                Column(Modifier.fillMaxWidth()) {
                    Slider(value=if(duration>0) (current.toFloat()/duration).coerceIn(0f,1f) else 0f,onValueChange={scrubbing=(it*duration).toLong()},
                        modifier=Modifier.fillMaxWidth().height(26.dp),enabled=seekable && duration>0 && error==null,onValueChangeFinished={scrubbing?.let(::jump);scrubbing=null},
                        colors=SliderDefaults.colors(thumbColor=Lime,activeTrackColor=Lime,inactiveTrackColor=Color.White.copy(.22f)))
                    Row(Modifier.fillMaxWidth().padding(top=1.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text(playTime(current),style=fonts.labelSmall,color=Color.White)
                        Spacer(Modifier.weight(1f))
                        Text(playTime(duration),style=fonts.labelSmall,color=quiet)
                    }
                }
                // Floating glass transport capsule. Sits on its own plane above the
                // gradient so it reads as a control surface, not part of the scrim.
                Row(Modifier.widthIn(max=430.dp).fillMaxWidth().clip(RoundedCornerShape(30.dp))
                        .background(Color.White.copy(.10f)).border(1.dp,Color.White.copy(.14f),RoundedCornerShape(30.dp))
                        .padding(horizontal=8.dp,vertical=3.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceEvenly) {
                    IconButton({switch(queue.index-1)},enabled=queue.index>0) {Icon(Icons.Rounded.SkipPrevious,"Previous track",tint=if(queue.index>0) Color.White else Color.White.copy(.24f))}
                    IconButton({jump(position-10000)},enabled=seekable) {Icon(Icons.Rounded.Replay10,"Back 10 seconds",Modifier.size(29.dp),tint=if(seekable) Color.White else Color.White.copy(.24f))}
                    FilledIconButton(::toggle,Modifier.size(if(immersive) 52.dp else 60.dp),enabled=error==null,colors=IconButtonDefaults.filledIconButtonColors(containerColor=Lime,contentColor=Ink)) {
                        Icon(if(ended) Icons.Rounded.Replay else if(playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,if(playing) "Pause" else "Play",Modifier.size(34.dp))
                    }
                    IconButton({jump(position+10000)},enabled=seekable) {Icon(Icons.Rounded.Forward10,"Forward 10 seconds",Modifier.size(29.dp),tint=if(seekable) Color.White else Color.White.copy(.24f))}
                    IconButton({switch(queue.index+1)},enabled=queue.index<queue.clips.lastIndex) {Icon(Icons.Rounded.SkipNext,"Next track",tint=if(queue.index<queue.clips.lastIndex) Color.White else Color.White.copy(.24f))}
                }
                if(!immersive) Spacer(Modifier.height(14.dp))
                Row(Modifier.widthIn(max=460.dp).fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    Tool(if(muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,if(muted) "Unmute" else "Mute",Color.White) {
                        muted=!muted;queue.muted=muted;val value=if(muted) 0f else 1f
                        if(alternate!=null && prepared) alternate.setVolume(value,value) else engine?.volume=value
                        touch++
                    }
                    TextButton({menu=1}) { Text("${speed.toString().removeSuffix(".0")}×",style=fonts.titleMedium,color=Color.White) }
                    Tool(Icons.Outlined.RepeatOne,"Repeat track",if(loop) Lime else quiet) {
                        loop=!loop;queue.loop=loop
                        if(alternate!=null && prepared) alternate.isLooping=loop else engine?.repeatMode=if(loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                        touch++
                    }
                    if(tracks.containsType(C.TRACK_TYPE_TEXT)) Tool(Icons.Outlined.Subtitles,"Subtitles",Color.White) {menu=2}
                    if(tracks.containsType(C.TRACK_TYPE_VIDEO) || tracks.groups.count {it.type==C.TRACK_TYPE_AUDIO}>0)
                        Tool(Icons.Outlined.HighQuality,"Quality and audio track",Color.White) {menu=4}
                    if(queue.clips.size>1) Tool(Icons.Rounded.QueueMusic,"Play queue",Color.White) {menu=3}
                    if(!audio) Tool(if(queue.fullscreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,"Toggle fullscreen",Color.White) {
                        queue.fullscreen=!queue.fullscreen
                        controls=true;touch++
                    }
                }
            }
        }
    }
    if (menu!=0) AlertDialog(onDismissRequest={menu=0},title={Text(when (menu) {1->"Playback speed";2->"Subtitles";3->"Play queue";else->"Quality & audio"})},text={
        if(menu==3) androidx.compose.foundation.lazy.LazyColumn {
            items(queue.clips.size) { i ->
                Text(queue.clips[i].node.name,Modifier.fillMaxWidth().clickable {if(i!=queue.index) switch(i);menu=0}.padding(vertical=13.dp),
                    color=if(i==queue.index) colors.primary else colors.onSurface,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        } else Column(Modifier.verticalScroll(rememberScrollState())) {
            if(menu==4 && engine!=null) {
                // Video quality = pick the rendition; media3 exposes them as track groups.
                val videoGroups=tracks.groups.filter {it.type==C.TRACK_TYPE_VIDEO}
                if (videoGroups.size>1) {
                    Text("Quality",Modifier.padding(top=4.dp),style=fonts.titleSmall,color=colors.onSurfaceVariant)
                    videoGroups.sortedByDescending { it.getTrackFormat(0).height }.forEach { group ->
                        val fmt=group.getTrackFormat(0)
                        val label=fmt.height.takeIf {it>0}?.let { "${it}p" } ?: fmt.label ?: "Video"
                        val selected=group.isTrackSelected(0)
                        Row(Modifier.fillMaxWidth().clickable {
                            engine.trackSelectionParameters=engine.trackSelectionParameters.buildUpon()
                                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup,0)).build();menu=0
                        }.padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text(label,Modifier.weight(1f),style=fonts.titleMedium,color=if(selected) colors.primary else colors.onSurface)
                            if(fmt.bitrate>0) Text("${(fmt.bitrate/1_000_000.0).roundToInt()} Mbps",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                            if(selected) Icon(Icons.Outlined.Check,null,Modifier.size(18.dp),colors.primary)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                val audioGroups=tracks.groups.filter {it.type==C.TRACK_TYPE_AUDIO}
                if (audioGroups.isNotEmpty()) {
                    Text("Audio track",Modifier.padding(top=8.dp),style=fonts.titleSmall,color=colors.onSurfaceVariant)
                    audioGroups.forEach { group ->
                        for (i in 0 until group.length) if (group.isTrackSupported(i)) {
                            val fmt=group.getTrackFormat(i)
                            val name=listOfNotNull(fmt.label,fmt.language?.uppercase(),fmt.channelCount.takeIf {it>0}?.let {"$it ch"}).joinToString("  ·  ").ifBlank { "Track ${i+1}" }
                            val selected=group.isTrackSelected(i)
                            Row(Modifier.fillMaxWidth().clickable {
                                engine.trackSelectionParameters=engine.trackSelectionParameters.buildUpon()
                                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup,i)).build();menu=0
                            }.padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                                Text(name,Modifier.weight(1f),style=fonts.titleMedium,color=if(selected) colors.primary else colors.onSurface)
                                if(selected) Icon(Icons.Outlined.Check,null,Modifier.size(18.dp),colors.primary)
                            }
                        }
                    }
                }
                if (engine.trackSelectionParameters.overrides.isNotEmpty()) {
                    TextButton({engine.trackSelectionParameters=engine.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).clearOverridesOfType(C.TRACK_TYPE_AUDIO).build();menu=0}) {Text("Automatic")}
                }
            }
            if(menu==1) listOf(.5f,.75f,1f,1.25f,1.5f,1.75f,2f).forEach { value ->
                Text(if(value==1f) "Normal" else "$value×",Modifier.fillMaxWidth().clickable {
                    speed=value;queue.speed=value;engine?.setPlaybackSpeed(value);menu=0
                }.padding(vertical=13.dp),style=fonts.titleMedium,color=if(value==speed) colors.primary else colors.onSurface)
            } else if(engine!=null) {
                listOf(C.TRACK_TYPE_AUDIO,C.TRACK_TYPE_TEXT).forEach { type ->
                    val streams=tracks.groups.filter {it.type==type}
                    if (streams.isNotEmpty()) {
                        Text(if(type==C.TRACK_TYPE_TEXT) "Subtitles" else "Audio",Modifier.padding(vertical=10.dp),style=fonts.titleSmall,color=colors.onSurfaceVariant)
                        if(type==C.TRACK_TYPE_TEXT) TextButton({engine.trackSelectionParameters=engine.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type,true).build();caption="";menu=0}) {Text("Off")}
                        streams.forEachIndexed { ix,g ->
                            for(i in 0 until g.length) if(g.isTrackSupported(i)) {
                                val fmt=g.getTrackFormat(i)
                                Text(fmt.label ?: fmt.language ?: "Track ${ix+1}",Modifier.fillMaxWidth().clickable {
                                    engine.trackSelectionParameters=engine.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type,false)
                                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup,i)).build();menu=0
                                }.padding(vertical=12.dp),color=if(g.isTrackSelected(i)) colors.primary else colors.onSurface)
                            }
                        }
                    }
                }
            }
        }
    },confirmButton={TextButton({menu=0}){Text("Close")}})
}

@Composable
private fun AudioCover(art:android.graphics.Bitmap?,modifier:Modifier) {
    Box(modifier.clip(RoundedCornerShape(14)).background(Brush.linearGradient(listOf(Color(0xFF536441),Color(0xFF232D23),Color(0xFF18221D)))),contentAlignment=Alignment.Center) {
        if(art!=null) Image(art.asImageBitmap(),"Album cover",Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        else {
            Canvas(Modifier.fillMaxSize()) {
                val radius=size.minDimension*.43f
                drawCircle(Color(0xFF141715),radius)
                repeat(12) { i->drawCircle(Color.White.copy(.1f),radius*(.36f+i*.052f),style=androidx.compose.ui.graphics.drawscope.Stroke(radius*.007f)) }
                drawCircle(Lime,radius*.36f)
            }
            Icon(Icons.Rounded.MusicNote,null,Modifier.fillMaxSize(.20f),Ink)
        }
    }
}

@Composable
private fun VideoFrame(engine:ExoPlayer?, fallback:MediaPlayer?, ratio:Float, playing:Boolean, modifier:Modifier) {
    Box(modifier.background(Color.Black),contentAlignment=Alignment.Center) {
        if(fallback!=null) key(fallback) {
            AndroidView(factory={ctx -> TextureView(ctx).apply {
                surfaceTextureListener=object:TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(t:SurfaceTexture,w:Int,h:Int) {
                        val surface=Surface(t)
                        try {runCatching {fallback.setSurface(surface)}} finally {surface.release()}
                    }
                    override fun onSurfaceTextureDestroyed(t:SurfaceTexture):Boolean {
                        runCatching {fallback.setSurface(null)};return true
                    }
                    override fun onSurfaceTextureUpdated(t:SurfaceTexture) = Unit
                    override fun onSurfaceTextureSizeChanged(t:SurfaceTexture,w:Int,h:Int) = Unit
                }
            }},modifier=Modifier.aspectRatio(ratio),onRelease={it.surfaceTextureListener=null},update={it.keepScreenOn=playing})
        } else if(engine!=null) AndroidView(factory={ context -> TextureView(context).also { engine.setVideoTextureView(it) } },
            modifier=Modifier.aspectRatio(ratio),onRelease={runCatching {engine.clearVideoTextureView(it)}},update={it.keepScreenOn=playing})
    }
}
