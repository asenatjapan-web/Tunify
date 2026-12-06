package com.example

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp

object DiagnosticInitializer {
    private const val TAG = "DiagnosticInitializer"
    private var isHandlerInstalled = false

    fun initialize(context: Context): Boolean {
        Log.i(TAG, "Starting Diagnostic initialization sequence")

        if (!isHandlerInstalled) {
            try {
                val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                    Log.e("TunifyFatalSafety", "FATAL CRASH INTERCEPTED on thread ${thread.name}: ${throwable.message}", throwable)
                    defaultHandler?.uncaughtException(thread, throwable)
                }
                isHandlerInstalled = true
            } catch (e: Exception) {
                Log.w(TAG, "Could not set uncaught exception handler", e)
            }
        }

        try {
            val firebaseApps = FirebaseApp.getApps(context)
            if (firebaseApps.isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
        } catch (e: Exception) {
            Log.e(TAG, "FirebaseApp initialization handled safely: ${e.message}")
        }

        return true
    }
}
