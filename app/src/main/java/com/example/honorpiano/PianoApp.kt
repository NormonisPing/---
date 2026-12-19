package com.example.honorpiano

import android.app.Application

class PianoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // App 启动即在后台线程预加载全套 88 键 OGG/WAV 采样，打开曲目时零延迟发声
        PianoSynthEngine.preloadAsync(this)
    }
}
