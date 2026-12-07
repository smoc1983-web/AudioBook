package com.audiobookdownloader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Scalable vector artwork. No bitmap atlas, upscaling or network dependency. */
internal fun abHolidayIconResource(icon:AbIcon):Int = when(icon) {
    AbIcon.SEARCH -> R.drawable.ab_holiday_search_hd
    AbIcon.BOOKS -> R.drawable.ab_holiday_books_hd
    AbIcon.PLAY, AbIcon.PAUSE -> R.drawable.ab_holiday_play_hd
    AbIcon.COLLECTIONS -> R.drawable.ab_holiday_collections_hd
    AbIcon.SETTINGS -> R.drawable.ab_holiday_settings_hd
    else -> 0
}

@Composable
internal fun AbHolidayIcon(icon:AbIcon,modifier:Modifier=Modifier) {
    val resource=abHolidayIconResource(icon)
    if(resource==0){AbIcon(icon,Color(0xFFFFD88B),modifier);return}
    Box(modifier.clip(if(icon==AbIcon.PLAY||icon==AbIcon.PAUSE)CircleShape else RoundedCornerShape(8.dp))) {
        Image(painterResource(resource),null,Modifier.fillMaxSize())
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
