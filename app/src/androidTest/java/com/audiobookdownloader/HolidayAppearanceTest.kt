package com.audiobookdownloader

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.weight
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
        val icon=BitmapFactory.decodeResource(context.resources,R.drawable.ab_holiday_icons)
        val backdrop=BitmapFactory.decodeResource(context.resources,R.drawable.ab_holiday_backdrop)
        val launcher=BitmapFactory.decodeResource(context.resources,R.drawable.ab_holiday_launcher)
        assertEquals(240,icon.width);assertEquals(48,icon.height)
        assertEquals(240,backdrop.width);assertEquals(480,backdrop.height)
        assertEquals(80,launcher.width);assertEquals(80,launcher.height)
        icon.recycle();backdrop.recycle();launcher.recycle()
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
