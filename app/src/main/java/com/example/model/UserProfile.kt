package com.example.model

data class UserProfile(
    val id: String = "user_guest",
    val displayName: String = "مستخدم الموسيقى",
    val email: String = "guest@mymusic.app",
    val avatarUri: String? = null,
    val isSignedIn: Boolean = false,
    val isGoogleUser: Boolean = false,
    val hasCompletedOnboarding: Boolean = false
)

