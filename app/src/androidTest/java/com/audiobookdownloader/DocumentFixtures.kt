package com.audiobookdownloader

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry

internal fun fixtureAuthority(base: Context): String =
    (if (BuildConfig.DEBUG) base else InstrumentationRegistry.getInstrumentation().context)
        .packageName + ".deletion-fixture"

/** Use the same DocumentsProvider implementation with real files in the isolated
 *  target process. The signed release exposes no provider for the test data. */
internal fun withTestDocuments(base: Context): Context {
    if (BuildConfig.DEBUG) return base
    check(Build.VERSION.SDK_INT >= 29)
    val info = ProviderInfo().apply {
        authority = fixtureAuthority(base)
        exported = true
        grantUriPermissions = true
        readPermission = "android.permission.MANAGE_DOCUMENTS"
        writePermission = readPermission
    }
    val provider = DeletionFixtureProvider().apply { attachInfo(base, info) }
    val resolver = ContentResolver.wrap(provider)
    return object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getContentResolver(): ContentResolver = resolver
    }
}
