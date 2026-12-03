package com.quizassistant

import android.app.Application
import android.util.Log
import com.quizassistant.core.telemetry.LogTags

class QuizAssistantApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Log.i(LogTags.PERF, "QuizAssistantApp started (Phase 1).")
    }
}
