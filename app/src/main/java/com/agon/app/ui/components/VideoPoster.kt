package com.agon.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agon.app.data.Frames
import com.agon.app.data.VideoItem
import com.agon.app.data.playTime

@Composable
fun VideoPoster(clip: VideoItem, modifier: Modifier, compact:Boolean=false) {
    val context=LocalContext.current.applicationContext
    val picture by produceState<Pair<Bitmap?, Long>>(null to clip.duration,clip) {
        value=null to clip.duration
        value=runCatching { Frames.load(context,clip) }.getOrDefault(null to clip.duration)
    }
    Box(modifier.background(Color(0xFF282B30)),contentAlignment=Alignment.Center) {
        picture.first?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop) }
        Box(Modifier.size(if(compact) 24.dp else 36.dp).background(Color.Black.copy(.53f),CircleShape),contentAlignment=Alignment.Center) {
            Icon(Icons.Rounded.PlayArrow,"Video",Modifier.size(if(compact) 16.dp else 24.dp),Color.White)
        }
        if (!compact && picture.second>0) Text(playTime(picture.second),Modifier.align(Alignment.BottomEnd).padding(6.dp)
            .background(Color.Black.copy(.73f), RoundedCornerShape(5.dp)).padding(horizontal=5.dp,vertical=1.dp),style=fonts.labelSmall,fontSize=11.sp,color=Color.White)
    }
}
