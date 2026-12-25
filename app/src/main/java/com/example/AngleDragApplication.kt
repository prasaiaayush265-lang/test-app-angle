package com.example

import android.app.Application
import com.example.data.AngleDragRepository

class AngleDragApplication : Application() {
    lateinit var repository: AngleDragRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = AngleDragRepository(applicationContext)
    }
}
