package com.yesilekran.app

import android.content.Context

/** Python tarafından çağrılan Kotlin nesnelerinin (Notifier, PowerCtl) ihtiyaç duyduğu uygulama bağlamı. */
object AppContext {
    @Volatile var ctx: Context? = null
}
