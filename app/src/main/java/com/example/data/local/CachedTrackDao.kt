package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CachedTrackDao {
    @Query("SELECT * FROM cached_tracks ORDER BY cachedAtEpochMs DESC")
    fun observeAll(): Flow<List<CachedTrackEntity>>

    @Query("SELECT * FROM cached_tracks WHERE trackId = :trackId LIMIT 1")
    suspend fun getById(trackId: String): CachedTrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CachedTrackEntity)

    @Query("UPDATE cached_tracks SET cachedBytes = :cachedBytes, totalBytes = :totalBytes, downloadStatus = :status WHERE trackId = :trackId")
    suspend fun updateProgress(trackId: String, cachedBytes: Long, totalBytes: Long, status: String)

    @Query("DELETE FROM cached_tracks WHERE trackId = :trackId")
    suspend fun deleteById(trackId: String)

    @Query("DELETE FROM cached_tracks")
    suspend fun clearAll()
}
