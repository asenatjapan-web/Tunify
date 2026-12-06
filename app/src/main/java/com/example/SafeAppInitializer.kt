package com.example

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp

object SafeAppInitializer {
    private const val TAG = "SafeAppInitializer"

    fun initialize(context: Context): Boolean {
        Log.d(TAG, "Starting Safe initialization sequence")
        var isSuccess = true

        try {
            val firebaseApps = FirebaseApp.getApps(context)
            if (firebaseApps.isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize FirebaseApp", e)
            isSuccess = false
        }

        return isSuccess
    }
}
