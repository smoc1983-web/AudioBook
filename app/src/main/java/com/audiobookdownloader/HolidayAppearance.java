package com.audiobookdownloader;

import android.content.Context;
import android.content.SharedPreferences;

/** One additive migration; later manual theme choices are never overwritten. */
final class HolidayAppearance {
    static final int ID=11;
    static final String APPLIED="holiday_fireplace_applied_v1";
    static final String PREVIOUS="holiday_fireplace_previous_theme";
    static void applyOnce(Context context) {
        applyOnce(context.getSharedPreferences("audiobook_downloader",Context.MODE_PRIVATE));
    }
    static synchronized boolean applyOnce(SharedPreferences prefs) {
        if(Boolean.TRUE.equals(prefs.getAll().get(APPLIED)))return false;
        int previous;
        if(prefs.contains("glass_theme"))previous=integer(prefs,"glass_theme",2);
        else switch(integer(prefs,"app_skin",1)){
            case 4:previous=1;break;
            case 2:case 5:previous=5;break;
            case 3:previous=3;break;
            default:previous=2;
        }
        if(previous<1||previous>10)previous=2;
        return prefs.edit().putInt(PREVIOUS,previous).putInt("glass_theme",ID)
            .putBoolean(APPLIED,true).commit();
    }
    static android.view.View backdrop(android.app.Activity activity,android.widget.ScrollView scroll) {
        if(!active(activity))return scroll;
        android.widget.FrameLayout frame=new android.widget.FrameLayout(activity);
        frame.setBackgroundColor(0xff09170f);
        android.widget.ImageView picture=new android.widget.ImageView(activity);
        picture.setImageResource(R.drawable.ab_holiday_backdrop_hd);
        picture.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        picture.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(picture,new android.widget.FrameLayout.LayoutParams(-1,-1));
        android.view.View scrim=new android.view.View(activity);
        scrim.setBackgroundColor(0x7309170f);
        frame.addView(scrim,new android.widget.FrameLayout.LayoutParams(-1,-1));
        scroll.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        frame.addView(scroll,new android.widget.FrameLayout.LayoutParams(-1,-1));
        return frame;
    }
    private static int integer(SharedPreferences prefs,String key,int fallback){
        Object value=prefs.getAll().get(key);
        return value instanceof Integer?(Integer)value:fallback;
    }
    static boolean active(Context c){
        return integer(c.getSharedPreferences("audiobook_downloader",Context.MODE_PRIVATE),"glass_theme",2)==ID;
    }
}
