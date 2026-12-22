package com.here.audiobridge

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import rikka.shizuku.Shizuku

/** يربط التطبيق بخدمة RemoteService التي يشغّلها Shizuku بصلاحيات shell. */
object RemoteClient {

    @Volatile
    var remote: IRemote? = null
        private set

    var onChanged: (() -> Unit)? = null

    private var bound = false

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            remote = if (binder != null && binder.pingBinder()) IRemote.Stub.asInterface(binder) else null
            onChanged?.invoke()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
            bound = false
            onChanged?.invoke()
        }
    }

    /** يربط وينتظر حتى تتصل الخدمة (أو تنتهي المهلة). من خيط خلفي. */
    fun await(ctx: Context, ms: Long = 4000): IRemote? {
        try { bind(ctx) } catch (_: Throwable) { return null }
        val end = System.currentTimeMillis() + ms
        while (remote == null && System.currentTimeMillis() < end) Thread.sleep(100)
        return remote
    }

    fun bind(ctx: Context) {
        if (bound || remote != null) return
        val args = Shizuku.UserServiceArgs(
            ComponentName(ctx.packageName, RemoteService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("remote")
            .debuggable(false)
            .version(maxOf(3, BuildConfig.BUILD_NUMBER))
        bound = true
        try {
            Shizuku.bindUserService(args, conn)
        } catch (t: Throwable) {
            bound = false
            throw t
        }
    }
}
