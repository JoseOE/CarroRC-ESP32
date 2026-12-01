package com.chema.carrorc

import android.app.Application

class App : Application() {
    /** Una sola conexión para toda la app: no se pierde si la pantalla se recrea. */
    val ble: CarBle by lazy { CarBle(this) }
}
