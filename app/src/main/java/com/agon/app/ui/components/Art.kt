package com.agon.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agon.app.R
import com.agon.app.data.*
import java.io.File

// The artwork uses a fixed set of paths. Parse them once, not during every scroll frame.
private val glyphs = java.util.concurrent.ConcurrentHashMap<String, Path>()
private fun path(d: String) = glyphs.getOrPut(d) { PathParser().parsePathString(d).toPath() }

enum class Mark(val lines: String) {
    Search("M20.7 20.7L16.3 16.3M18.2 10.65A7.55 7.55 0 1 1 3.1 10.65A7.55 7.55 0 1 1 18.2 10.65Z"),
    Gear("M9.5 3.8Q9.7 2 11.2 2H12.8Q14.3 2 14.5 3.8L14.6 4.3Q15.6 4.7 16.65 5.45L17.35 5.15Q18.85 4.5 19.65 5.85L20.65 7.6Q21.3 8.8 20.2 9.7L19.5 10.25Q19.9 12 19.5 13.75L20.2 14.3Q21.3 15.2 20.65 16.4L19.65 18.15Q18.85 19.5 17.35 18.85L16.65 18.55Q15.6 19.3 14.6 19.7L14.5 20.2Q14.3 22 12.8 22H11.2Q9.7 22 9.5 20.2L9.4 19.7Q8.4 19.3 7.35 18.55L6.65 18.85Q5.15 19.5 4.35 18.15L3.35 16.4Q2.7 15.2 3.8 14.3L4.5 13.75Q4.1 12 4.5 10.25L3.8 9.7Q2.7 8.8 3.35 7.6L4.35 5.85Q5.15 4.5 6.65 5.15L7.35 5.45Q8.4 4.7 9.4 4.3ZM15.35 12A3.35 3.35 0 1 1 8.65 12A3.35 3.35 0 1 1 15.35 12Z"),
    Home("M3.2 10Q3.2 8.8 4.1 8L10.45 2.95Q12 1.75 13.55 2.95L19.9 8Q20.8 8.8 20.8 10V18.7Q20.8 21.2 18.3 21.2H15.4Q14.4 21.2 14.4 20.1V15.5Q14.4 14.4 13.3 14.4H10.7Q9.6 14.4 9.6 15.5V20.1Q9.6 21.2 8.6 21.2H5.7Q3.2 21.2 3.2 18.7Z"),
    Files("M2.4 7Q2.4 4 5.3 4H9L11.5 6.6H18.8Q21.6 6.6 21.6 9.4V17.4Q21.6 20.2 18.8 20.2H5.2Q2.4 20.2 2.4 17.4ZM2.9 10H21.1"),
    Star("M11.06 3.15Q12 1.6 12.94 3.15L15.45 8.15L20.95 9Q22.4 9.27 21.27 10.67L17.34 14.57L18.23 20.02Q18.46 21.75 16.88 20.93L12 18.35L7.12 20.93Q5.54 21.75 5.77 20.02L6.66 14.57L2.73 10.67Q1.6 9.27 3.05 9L8.55 8.15Z"),
    Clock("M3 5V10H8M3.45 9.45C5.1 3.6 11.95 1.1 17 4.35C22.55 7.95 22.5 15.85 17.5 19.4C12.6 22.9 5.4 20.8 3.4 15M12 7.3V12.5L15.1 14.35"),
    Compress("M2.6 2.6L9.1 9.1M3.9 9.1H9.1V3.9M21.4 2.6L14.9 9.1M20.1 9.1H14.9V3.9M2.6 21.4L9.1 14.9M3.9 14.9H9.1V20.1M21.4 21.4L14.9 14.9M20.1 14.9H14.9V20.1"),
    Extract("M3 12.4V18.3Q3 20.7 5.5 20.7H18.5Q21 20.7 21 18.3V12.4M2.5 12.4H7L8.9 15H15.1L17 12.4H21.5M2.5 12.4L4.5 7.3H6M21.5 12.4L19.5 7.3H18M12 11V2.3M8.45 5.85L12 2.3L15.55 5.85"),
    Phone("M7.9 2H16.1Q18.2 2 18.2 4.3V19.7Q18.2 22 16.1 22H7.9Q5.8 22 5.8 19.7V4.3Q5.8 2 7.9 2ZM10.6 18.55H13.4"),
    Arrow("M9 5.4L15.6 12L9 18.6"),
    Bars("M4 7H12M16 7H20M4 17H7M11 17H20M16 7A2 2 0 1 1 12 7A2 2 0 1 1 16 7M11 17A2 2 0 1 1 7 17A2 2 0 1 1 11 17")
}

@Composable
fun Line(mark: Mark, size: Dp = 24.dp, color: Color = LocalContentColor.current, filled: Boolean = false, stroke: Float = 1.9f) {
    val shape = remember(mark) { path(mark.lines) }
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) {
            if (filled && mark != Mark.Clock) drawPath(shape, color)
            drawPath(shape, color, style = Stroke(if (filled) 1.45f else stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun Logo() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.vale_mark), null, Modifier.size(33.dp),colorFilter=if(colors.background.luminance()>.5f) ColorFilter.tint(colors.primary) else null)
        Spacer(Modifier.width(9.dp))
        Text("Zipvale", style = MaterialTheme.typography.headlineLarge, color=colors.onBackground, fontSize=27.sp, maxLines=1)
    }
}

val categoryColors = listOf(Color(0xFF66E1BD),Color(0xFFFFC05B),Color(0xFFAB99FF),Color(0xFF7AB1FF),
    Color(0xFF64D6F1),Color(0xFFFF787B),Color(0xFF91DC7B),Color(0xFFFF9766))

@Composable
fun QuickArt(index: Int, small: Boolean = false, compact:Boolean=false) {
    val dim = if (small) 39.dp else if(compact) 49.dp else 54.dp
    val tint=categoryColors[index]
    val dark=colors.surface.luminance()<.4f
    val icon=when(index) {
        0 -> Icons.Rounded.FileDownload
        1 -> Icons.Rounded.FolderZip
        2 -> Icons.Rounded.Image
        3 -> Icons.Rounded.Description
        4 -> Icons.Rounded.Headphones
        5 -> Icons.Rounded.SmartDisplay
        6 -> Icons.Rounded.Widgets
        else -> Icons.Rounded.Layers
    }
    Box(Modifier.size(dim).background(tint.copy(alpha=if (dark) .145f else .22f),RoundedCornerShape(dim*.33f)),contentAlignment=Alignment.Center) {
        Icon(icon,null,Modifier.size(dim * if (index==5 || index==1) .61f else .56f),if (dark) tint else lerp(tint,Color.Black,.27f))
    }
}

@Composable
fun FileArt(n: Node, file: File? = null, size: Dp = 44.dp, archive: Book? = null) {
    val t = n.type
    if (t == Kind.Video) {
        if (file!=null) VideoPoster(VideoItem.local(file,n), Modifier.size(size).clip(RoundedCornerShape(10.dp)), compact=true)
        else QuickArt(5,small=true)
        return
    }
    if (t == Kind.Image && (file != null || archive != null)) {
        val thumbnail by produceState<android.graphics.Bitmap?>(null, n, file, archive) {
            value = Pictures.thumbnail(n, file, archive)
        }
        val loaded = thumbnail
        if (loaded != null) {
            Image(loaded.asImageBitmap(), null, Modifier.size(size).clip(RoundedCornerShape(size*.22f)), contentScale=ContentScale.Crop)
            return
        }
    }
    val ext = n.ext
    val label = when {
        ext == "001" -> extension(n.name.substringBeforeLast('.')).uppercase()
        t == Kind.Archive -> ext.uppercase().take(4)
        ext.length in 1..4 -> ext.uppercase()
        else -> "FILE"
    }
    val palette = when {
        ext == "7z" -> Color(0xFFAC86FF) to Color(0xFF8050DF)
        ext == "rar" -> Color(0xFFFF8E85) to Color(0xFFDF5269)
        ext == "apk" || ext == "gz" || ext == "tar" -> Color(0xFF4CCBA7) to Color(0xFF04977C)
        t == Kind.Archive -> Color(0xFFFFBD47) to Color(0xFFF3931C)
        ext == "pdf" -> Color(0xFFFF7977) to Color(0xFFE94C4F)
        t == Kind.Image -> Color(0xFFAA94F9) to Color(0xFF8056DF)
        t == Kind.Audio || t == Kind.Video -> Color(0xFFFF83A3) to Color(0xFFDB4A82)
        ext in setOf("csv", "xls", "xlsx") -> Color(0xFF38C490) to Color(0xFF099473)
        t == Kind.Document -> Color(0xFF6FB2FB) to Color(0xFF3F83E6)
        else -> Color(0xFFA0B2BC) to Color(0xFF617989)
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (n.folder) {
            Canvas(Modifier.fillMaxSize()) {
                scale(this.size.width/44f, pivot = Offset.Zero) {
                    drawPath(path("M1 11Q1 6 6 6H16L20.7 10H38Q43 10 43 15V33Q43 38 38 38H6Q1 38 1 33Z"), Color(0xFFD8911B))
                    drawRoundRect(Color(0xFFFFEED4), Offset(5f,12.6f),Size(34f,15f),CornerRadius(2f))
                    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFFFD17D),Color(0xFFF1A534)),15f,38f),Offset(1f,15f),Size(42f,23f),CornerRadius(4f))
                }
            }
        } else {
            Canvas(Modifier.fillMaxSize()) {
                scale(this.size.width / 44f, pivot = Offset.Zero) {
                    drawPath(path("M4.5 6Q4.5 0 10.5 0H26L39.5 13.5V38Q39.5 44 33.5 44H10.5Q4.5 44 4.5 38Z"), Brush.verticalGradient(listOf(palette.first, palette.second), 0f,44f))
                    drawPath(path("M26 0V8.2Q26 13.5 31.3 13.5H39.5Z"), Color.White.copy(.52f))
                    if (t == Kind.Archive) {
                        repeat(8) { i ->
                            drawRect(Color.White.copy(.98f), Offset(if (i%2==0) 18.35f else 21.15f, i*2.28f), Size(3.35f, 2.35f))
                        }
                        drawPath(path("M18.45 20.5Q18.65 18.3 20.6 18.3H22.35Q24.1 18.3 24.45 20.5L25.25 24.3Q25.5 26.4 23.2 26.4H19.7Q17.4 26.4 17.7 24.3Z"), Color.White)
                        drawRoundRect(palette.first, Offset(19.95f,22.25f), Size(3.05f,2.1f), CornerRadius(.9f))
                    } else if (ext == "pdf") {
                        drawPath(path("M13 24C20 12 22 5 19.4 5.8C16.5 6.5 22 21 30 21Q32 19.5 29 18C26 17 7 22 12 25Z"),Color.White,style=Stroke(1.6f,cap=StrokeCap.Round,join=StrokeJoin.Round))
                    } else {
                        repeat(3) { i -> drawLine(Color.White.copy(.9f),Offset(13.4f,15.8f+4.2f*i),Offset(if (i==2) 24f else 30.5f,15.8f+i*4.2f),2f,StrokeCap.Round) }
                    }
                }
            }
            Text(label, Modifier.align(Alignment.BottomCenter).padding(bottom=size*.068f), fontSize = (size.value * (if (label.length > 3) .205f else .247f)).sp, lineHeight = (size.value * .28f).sp, fontWeight = FontWeight.ExtraBold, letterSpacing = .15.sp, color = Color.White, maxLines = 1)
        }
    }
}
