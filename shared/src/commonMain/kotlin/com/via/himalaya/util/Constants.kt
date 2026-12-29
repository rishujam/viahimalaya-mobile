package com.via.himalaya.util

object Constants {

    const val GOOGLE_WEB_CLIENT_ID = "401460108528-69t2j2vh01nrc0vq4cinse75bg0b0fm6.apps.googleusercontent.com"

    object Map {
        /**
         * The one style the app renders AND downloads tiles for.
         *
         * These must never diverge. Offline packs are style-specific: tiles
         * fetched for one style do not satisfy another, so a mismatch means the
         * download silently pulls imagery nobody ever looks at and the map comes
         * up blank once the HTTP cache expires.
         *
         * Value equals Mapbox's Style.SATELLITE_STREETS. Kept as a plain string
         * so shared code can reference it without depending on the Android SDK.
         */
        const val STYLE_URI = "mapbox://styles/mapbox/satellite-streets-v12"
    }

    object Events {
        const val API_ERROR = "api_error"
        /**
         * Sign-in did not finish. step = google (the account screen) | firebase
         * (checking the token); error = the exception's class; message = its text,
         * cut to GA4's 100 characters.
         */
        const val SIGN_IN_FAILED = "sign_in_failed"
        /** The account was deleted from Profile; provider = google | apple. */
        const val ACCOUNT_DELETED = "account_deleted"
        /**
         * Account deletion did not finish, or a part of it failed.
         * step = google | apple (the confirm sheet) | apple_revoke (cancelling
         * Apple's access; the deletion still goes on) | firebase.
         */
        const val ACCOUNT_DELETE_FAILED = "account_delete_failed"

        // The funnel: search -> trek_view -> download_click -> download_complete
        // -> trek_start. Firebase stamps each with its time and the account id.
        /** A search that returned. Firebase's own "search" event and search_term. */
        const val SEARCH = "search"
        /** A trek's detail screen opened; source = search | list | downloads. */
        const val TREK_VIEW = "trek_view"
        /** Download tapped; result = started | already_downloaded | limit_reached | not_loaded. */
        const val DOWNLOAD_CLICK = "download_click"
        /** The trek is on the phone, map tiles and all. */
        const val DOWNLOAD_COMPLETE = "download_complete"
        const val DOWNLOAD_FAILED = "download_failed"
        // The download was stopped (the service was destroyed), not a failure.
        const val DOWNLOAD_CANCELLED = "download_cancelled"
        /** Start Trek tapped, with location allowed; in_area = yes | no. */
        const val TREK_START = "trek_start"
        /**
         * A step or a mishap of a hike or trail recording, sent when there is
         * internet. type = start | stop | paused_still | resumed_moving | gps_gap |
         * battery_low | recording_lost | resumed_after_loss | recorder_error |
         * keep_alive_failed; kind = hike | trail; at = when it happened (ISO time);
         * plus per type: by, km, minutes, reason, gap_min, cause, paused_min, battery.
         */
        const val RECORDER = "recorder_event"
    }

}