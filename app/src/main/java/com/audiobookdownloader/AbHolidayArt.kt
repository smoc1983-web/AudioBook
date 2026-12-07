package com.audiobookdownloader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Crops from the approved original concept, bundled offline as a single WebP atlas. */
private object HolidayAtlas {
    @Volatile private var tiles:List<Bitmap>?=null
    @Synchronized fun icons(context:android.content.Context):List<Bitmap> {
        tiles?.let{return it}
        val atlas=BitmapFactory.decodeResource(context.resources,R.drawable.ab_holiday_icons)
        require(atlas.width==240 && atlas.height==48)
        return (0..4).map {Bitmap.createBitmap(atlas,it*48,0,48,48)}.also{tiles=it}
    }
}
@Composable
internal fun AbHolidayIcon(icon:AbIcon,modifier:Modifier=Modifier) {
    val index=when(icon){
        AbIcon.SEARCH->0;AbIcon.BOOKS->1;AbIcon.PLAY,AbIcon.PAUSE->2
        AbIcon.COLLECTIONS->3;AbIcon.SETTINGS->4;else->-1
    }
    if(index<0){AbIcon(icon,Color(0xFFFFD88B),modifier);return}
    val context=LocalContext.current
    val image=remember(index){runCatching{HolidayAtlas.icons(context)[index].asImageBitmap()}.getOrNull()}
    if(image==null){AbIcon(icon,Color(0xFFFFD88B),modifier);return}
    Box(modifier.clip(if(index==2)CircleShape else RoundedCornerShape(8.dp))) {
        Image(image,null,Modifier.fillMaxSize())
        if(icon==AbIcon.PAUSE) Canvas(Modifier.fillMaxSize()) {
            val r=size.minDimension*.245f
            drawCircle(Color(0xFF471512),r)
            val bar=size.minDimension*.075f
            val h=size.minDimension*.26f
            for(sign in listOf(-1f,1f))drawRoundRect(Color(0xFFFFD88B),
                topLeft=Offset(center.x+sign*size.minDimension*.075f-bar/2,center.y-h/2),
                size=Size(bar,h),cornerRadius=androidx.compose.ui.geometry.CornerRadius(bar*.18f))
        }
    }
}
