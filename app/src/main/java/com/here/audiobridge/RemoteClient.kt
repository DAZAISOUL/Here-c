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

    fun bind(ctx: Context) {
        if (bound || remote != null) return
        val args = Shizuku.UserServiceArgs(
            ComponentName(ctx.packageName, RemoteService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("remote")
            .debuggable(false)
            .version(2)
        bound = true
        try {
            Shizuku.bindUserService(args, conn)
        } catch (t: Throwable) {
            bound = false
            throw t
        }
    }
}
