package com.via.himalaya.data.local

interface UserPreferences {

    /**
     * The version of the content terms the user last agreed to, or null if they
     * never have. Compared with the version this build asks for, so a change to
     * the terms brings the checkbox back and nothing else does.
     */
    suspend fun getAcceptedContentTerms(): String?

    suspend fun setAcceptedContentTerms(version: String)

    /**
     * Whether the one-time hint on the trek screen - "tap a lighter path to add
     * it to your route" - has been shown. Once true it never shows again, on any
     * trek (HANDOFF section 53 item 9).
     */
    suspend fun isRouteHintShown(): Boolean

    suspend fun setRouteHintShown()
}
