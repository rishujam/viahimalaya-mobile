package com.via.himalaya.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class UserPreferencesImpl(
    private val dataStore: DataStore<Preferences>
) : UserPreferences {
    
    private companion object {
        val USER_EMAIL_KEY = stringPreferencesKey("user_email")
        val NAME = stringPreferencesKey("name")
        val CONTENT_TERMS_VERSION = stringPreferencesKey("content_terms_version")
        val ROUTE_HINT_SHOWN = booleanPreferencesKey("route_hint_shown")
    }

    override suspend fun getAcceptedContentTerms(): String? =
        dataStore.data.map { it[CONTENT_TERMS_VERSION] }.first()

    override suspend fun setAcceptedContentTerms(version: String) {
        dataStore.edit { it[CONTENT_TERMS_VERSION] = version }
    }

    override suspend fun isRouteHintShown(): Boolean =
        dataStore.data.map { it[ROUTE_HINT_SHOWN] ?: false }.first()

    override suspend fun setRouteHintShown() {
        dataStore.edit { it[ROUTE_HINT_SHOWN] = true }
    }
}
