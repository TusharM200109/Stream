package com.example.data.firebase

import android.content.Context
import com.example.R
import com.example.model.FavoriteTrackDoc
import com.example.model.MediaTrack
import com.example.model.PlaylistDoc
import com.example.model.PlaylistTrackDoc
import com.example.model.ThemeMode
import com.example.model.UserProfileDoc
import com.example.model.toFirestoreTrackPayload
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlin.math.max

class SyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun observeUserProfile(userId: String): Flow<UserProfileDoc?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val docRef = db.collection("users").document(uid)
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        UserProfileDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    unwrapAndThrow(error, OperationType.GET, docRef.path, uid)
                }
        )
    }

    suspend fun ensureUserProfile(userId: String, displayName: String?): Result<Unit> {
        val docPath = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val docRef = db.collection("users").document(uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val safeName = displayName?.trim()?.take(80)?.ifBlank { "PulseStream User" } ?: "PulseStream User"
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "themeMode" to ThemeMode.DYNAMIC.name,
                    "offlineOnly" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateUserPreferences(
        userId: String,
        themeMode: ThemeMode,
        offlineOnly: Boolean
    ): Result<Unit> {
        val docPath = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            db.collection("users").document(uid).update(
                mapOf(
                    "themeMode" to themeMode.name,
                    "offlineOnly" to offlineOnly,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    fun observePlaylists(userId: String): Flow<List<PlaylistDoc>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val path = "users/$uid/playlists"
        emitAll(
            db.collection("users").document(uid).collection("playlists")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PlaylistDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    unwrapAndThrow(error, OperationType.LIST, path, uid)
                }
        )
    }

    suspend fun createPlaylist(
        userId: String,
        name: String,
        description: String = ""
    ): Result<String> {
        var path = "users/$userId/playlists"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val cleanName = name.trim().take(80)
            require(cleanName.isNotEmpty()) { "Playlist name cannot be empty" }
            val cleanDesc = description.trim().take(300)
            val docRef = db.collection("users").document(uid).collection("playlists").document()
            path = docRef.path
            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "name" to cleanName,
                "description" to cleanDesc.takeIf { it.isNotEmpty() },
                "trackCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            @Suppress("UNCHECKED_CAST")
            docRef.set(payload.filterValues { it != null } as Map<String, Any>).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deletePlaylist(userId: String, playlistId: String): Result<Unit> {
        val path = "users/$userId/playlists/$playlistId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            require(playlistId.isNotBlank()) { "Playlist ID required" }
            db.collection("users").document(uid)
                .collection("playlists").document(playlistId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observePlaylistTracks(userId: String, playlistId: String): Flow<List<PlaylistTrackDoc>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val path = "users/$uid/playlists/$playlistId/tracks"
        emitAll(
            db.collection("users").document(uid)
                .collection("playlists").document(playlistId)
                .collection("tracks")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PlaylistTrackDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    unwrapAndThrow(error, OperationType.LIST, path, uid)
                }
        )
    }

    suspend fun addTrackToPlaylist(
        userId: String,
        playlistId: String,
        track: MediaTrack
    ): Result<Unit> {
        val path = "users/$userId/playlists/$playlistId/tracks/${track.sanitizedDocId}"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val playlistRef = db.collection("users").document(uid)
                .collection("playlists").document(playlistId)
            val trackRef = playlistRef.collection("tracks").document(track.sanitizedDocId)

            db.runTransaction { tx ->
                val playlistSnap = tx.get(playlistRef)
                if (!playlistSnap.exists()) {
                    throw IllegalStateException("Playlist does not exist")
                }
                val existingTrackSnap = tx.get(trackRef)
                val currentCount = playlistSnap.getLong("trackCount") ?: 0L
                val payload = track.toFirestoreTrackPayload(userId = uid, playlistId = playlistId)
                if (!existingTrackSnap.exists()) {
                    tx.set(trackRef, payload)
                    val updates = mutableMapOf<String, Any>(
                        "trackCount" to (currentCount + 1L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (track.thumbnailUrl.isNotBlank()) {
                        updates["coverUrl"] = track.thumbnailUrl.take(500)
                    }
                    tx.update(playlistRef, updates)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun removeTrackFromPlaylist(
        userId: String,
        playlistId: String,
        trackDocId: String
    ): Result<Unit> {
        val path = "users/$userId/playlists/$playlistId/tracks/$trackDocId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val playlistRef = db.collection("users").document(uid)
                .collection("playlists").document(playlistId)
            val trackRef = playlistRef.collection("tracks").document(trackDocId)

            db.runTransaction { tx ->
                val playlistSnap = tx.get(playlistRef)
                val trackSnap = tx.get(trackRef)
                if (trackSnap.exists()) {
                    tx.delete(trackRef)
                    if (playlistSnap.exists()) {
                        val currentCount = playlistSnap.getLong("trackCount") ?: 0L
                        tx.update(
                            playlistRef,
                            mapOf(
                                "trackCount" to max(0L, currentCount - 1L),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeFavorites(userId: String): Flow<List<FavoriteTrackDoc>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val path = "users/$uid/favorites"
        emitAll(
            db.collection("users").document(uid).collection("favorites")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FavoriteTrackDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    unwrapAndThrow(error, OperationType.LIST, path, uid)
                }
        )
    }

    suspend fun setFavorite(
        userId: String,
        track: MediaTrack,
        isFavorite: Boolean
    ): Result<Unit> {
        val docId = track.sanitizedDocId
        val path = "users/$userId/favorites/$docId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val docRef = db.collection("users").document(uid).collection("favorites").document(docId)
            if (isFavorite) {
                val payload = track.toFirestoreTrackPayload(userId = uid)
                docRef.set(payload).await()
            } else {
                docRef.delete().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private fun unwrapAndThrow(
        error: Throwable,
        operationType: OperationType,
        path: String,
        expectedUid: String
    ): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) {
            throw error
        }
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }
}
