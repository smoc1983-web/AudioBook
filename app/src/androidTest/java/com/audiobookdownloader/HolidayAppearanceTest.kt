package com.audiobookdownloader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.VectorDrawable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class HolidayAppearanceTest {
    @get:Rule val compose=createComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun updateAppliesHolidayExactlyOnceAndKeepsUserData() {
        val prefs=context.getSharedPreferences("qa-holiday-migration",0)
        try {
            prefs.edit().clear().putInt("glass_theme",10).putString("custom_background_uri","content://fixture/background")
                .putString("shelves_v1","fixture-collection").putInt("book_position_fixture",8123).commit()
            assertTrue(HolidayAppearance.applyOnce(prefs))
            assertEquals(11,abReadGlassSkin(prefs))
            assertEquals("Новогодний камин",abTheme(11).name)
            assertEquals(10,prefs.getInt(HolidayAppearance.PREVIOUS,0))
            assertEquals("content://fixture/background",prefs.getString("custom_background_uri",null))
            assertEquals("fixture-collection",prefs.getString("shelves_v1",null))
            assertEquals(8123,prefs.getInt("book_position_fixture",0))
            prefs.edit().putInt("glass_theme",5).commit()
            assertFalse(HolidayAppearance.applyOnce(prefs))
            assertEquals(5,abReadGlassSkin(prefs))
            assertEquals(11,AbGlassThemes.size)
        }finally{prefs.edit().clear().commit()}
    }

    @Test fun bundledArtworkAndActualNavigationRender() {
        val icons=listOf(AbIcon.SEARCH,AbIcon.BOOKS,AbIcon.PLAY,AbIcon.COLLECTIONS,AbIcon.SETTINGS)
        val resources=icons.map(::abHolidayIconResource)+R.drawable.ab_holiday_launcher_hd+R.drawable.ab_holiday_backdrop_hd
        assertEquals(7,resources.distinct().size)
        for(resource in resources) {
            val drawable=context.getDrawable(resource)
            assertTrue("Artwork must be vector, never a small stretched bitmap",drawable is VectorDrawable)
            val wallpaper=resource==R.drawable.ab_holiday_backdrop_hd
            val width=if(wallpaper)1080 else 432
            val height=if(wallpaper)2340 else 432
            val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            drawable!!.setBounds(0,0,width,height)
            drawable.draw(Canvas(bitmap))
            assertTrue("Artwork must not be blank",android.graphics.Color.alpha(bitmap.getPixel(width/2,height/2))>0)
            TestBitmapExports.write(context,bitmap,context.resources.getResourceEntryName(resource)+".png")
            bitmap.recycle()
        }
        assertNotNull(context.getDrawable(R.mipmap.ic_launcher))
        var settings=0
        compose.setContent {
            var page by remember{mutableStateOf(AppPage.SEARCH)}
            val theme=abTheme(HolidayAppearance.ID)
            Box(Modifier.fillMaxSize()) {
                AbThemeBackdrop(theme,null,Modifier.fillMaxSize())
                Column(Modifier.fillMaxSize()){
                    Box(Modifier.weight(1f))
                    AbBottomNavigation(page,theme,{page=it},{settings++})
                }
            }
        }
        compose.onNodeWithText("Книги").performClick()
        compose.onNodeWithText("Плеер").performClick()
        compose.onNodeWithText("Коллекции").performClick()
        compose.onNodeWithText("Поиск").performClick()
        compose.onNodeWithText("Настройки").performClick()
        compose.runOnIdle{assertEquals(1,settings)}
        val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
        TestBitmapExports.write(context,bitmap,"holiday-navigation.png")
    }
}
