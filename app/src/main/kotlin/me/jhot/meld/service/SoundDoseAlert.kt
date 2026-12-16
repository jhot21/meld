package me.jhot.meld.service

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Calls [post] each time protection starts failing and [cancel] each time it stops. */
internal suspend fun Flow<Boolean>.driveAlert(post: () -> Unit, cancel: () -> Unit) {
    distinctUntilChanged().collect { failing -> if (failing) post() else cancel() }
}
