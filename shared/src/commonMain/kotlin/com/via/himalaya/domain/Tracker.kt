package com.via.himalaya.domain

interface Tracker {

    fun track(event: String, params: Map<String, String>)

    /** The Firebase account id, or null on sign-out. Never an email. */
    fun setUser(userId: String?)

}