package com.via.himalaya.domain.model

data class UserProfile(
    /** Firebase account id. The Analytics user id: never the email (Google forbids it). */
    val uid: String = "",
    val photoUrl: String? = null,
    val name: String? = null,
    val email: String,
    val treks: Int = 0,
    val distance: Int = 0
)
