package com.dsu.extended.service

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import com.dsu.extended.IPrivilegedService

class Connection : ServiceConnection {

    @Volatile
    var SERVICE: IPrivilegedService? = null

    fun set(service: IPrivilegedService?) {
        val current = SERVICE
        if (current == null || current.asBinder()?.isBinderAlive != true) {
            SERVICE = service
        }
    }

    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
        set(IPrivilegedService.Stub.asInterface(service))
    }

    override fun onServiceDisconnected(name: ComponentName?) {
        SERVICE = null
    }

    override fun onBindingDied(name: ComponentName?) {
        SERVICE = null
    }

    override fun onNullBinding(name: ComponentName?) {
        SERVICE = null
    }
}
