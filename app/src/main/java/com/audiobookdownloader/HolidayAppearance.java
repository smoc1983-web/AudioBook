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
        if(prefs.getBoolean(APPLIED,false))return false;
        int previous;
        if(prefs.contains("glass_theme"))previous=prefs.getInt("glass_theme",2);
        else switch(prefs.getInt("app_skin",1)){
            case 4:previous=1;break;
            case 2:case 5:previous=5;break;
            case 3:previous=3;break;
            default:previous=2;
        }
        if(previous<1||previous>10)previous=2;
        return prefs.edit().putInt(PREVIOUS,previous).putInt("glass_theme",ID)
            .putBoolean(APPLIED,true).commit();
    }
    static boolean active(Context c){
        return c.getSharedPreferences("audiobook_downloader",Context.MODE_PRIVATE).getInt("glass_theme",2)==ID;
    }
}
