package com.aaron.nasmoviestv.repo

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VodSnapshotCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun warmDiskCopyRemainsReadableDuringBlockedProviderRefresh() = runBlocking {
        val key = VodSnapshotCache.key("movie", "playlist", "user")
        val first = VodSnapshotCache(folder.root, String.serializer())
        assertEquals("cached", first.refresh(key, false) { "cached" })
        val afterRestart = VodSnapshotCache(folder.root, String.serializer())
        assertEquals("cached", afterRestart.read(key))
        assertNull(afterRestart.read(VodSnapshotCache.key("movie", "playlist", "another user")))
        val started = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val request = async { afterRestart.refresh(key, true) { started.complete(Unit); proceed.await(); "new" } }
        withTimeout(2_000) { started.await() }
        try { assertEquals("cached", withTimeout(1_000) { afterRestart.read(key) }) }
        finally { proceed.complete(Unit) }
        assertEquals("new", request.await())
        assertEquals("new", afterRestart.read(key))
    }

    @Test fun distinctPlaylistsAndKindsHaveDifferentKeys() {
        assertNotEquals(VodSnapshotCache.key("movies", "a"), VodSnapshotCache.key("series", "a"))
        assertNotEquals(VodSnapshotCache.key("movies", "a"), VodSnapshotCache.key("movies", "b"))
    }
}
