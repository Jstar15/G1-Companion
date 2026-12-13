package com.jstar.g1companion.core

import com.jstar.g1companion.repository.G1Repository

/**
 * Process-wide handle to the shared [G1Repository].
 *
 * Needed by components that Android instantiates itself (the notification-mirror service) and that
 * therefore cannot receive constructor injection. MainActivity registers the repository on create.
 */
object G1Runtime {
    @Volatile
    var repository: G1Repository? = null

    /** True when the glasses are connected and lists can be pushed. */
    fun isConnected(): Boolean = repository?.isConnected?.value == true
}
