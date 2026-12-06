package com.example.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val localUri: String = "",
    val title: String = "",
    val artist: String = "Unknown Artist",
    val album: String = "Tunify",
    val durationMs: Long = 0L,
    val coverUri: String? = null,
    val isDownloaded: Boolean = false,
    val sourceUrl: String? = null,
    val isFavorite: Boolean = false,
    val playCount: Int = 0,
    val lastPlayedTimestamp: Long = 0L,
    val addedDate: Long = System.currentTimeMillis(),
    val fileSize: Long = 0L
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String = "",
    val description: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val coverUri: String? = null
)

@Entity(tableName = "playlist_songs", primaryKeys = ["playlistId", "songId"])
data class PlaylistSongCrossRef(
    val playlistId: Long,
    val songId: Long,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "followed_artists")
data class FollowedArtistEntity(
    @PrimaryKey val artistName: String,
    val avatarUrl: String = "",
    val genre: String = "",
    val userId: String = "",
    val followedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "deleted_songs")
data class DeletedSongEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val localUri: String = "",
    val title: String = "",
    val artist: String = "",
    val sourceUrl: String? = null,
    val deletedAt: Long = System.currentTimeMillis()
)

@Dao
interface SongDao {
    @Query("SELECT * FROM songs ORDER BY addedDate DESC")
    fun getAllSongs(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs ORDER BY addedDate DESC")
    suspend fun getAllSongsOnce(): List<SongEntity>

    @Query("SELECT * FROM songs WHERE isFavorite = 1 ORDER BY addedDate DESC")
    fun getFavoriteSongs(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE isDownloaded = 1 ORDER BY addedDate DESC")
    fun getDownloadedSongs(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE lastPlayedTimestamp > 0 ORDER BY lastPlayedTimestamp DESC LIMIT 30")
    fun getRecentlyPlayed(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs ORDER BY addedDate DESC LIMIT 30")
    fun getRecentlyAdded(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE id = :id LIMIT 1")
    suspend fun getSongById(id: Long): SongEntity?

    @Query("SELECT * FROM songs WHERE localUri = :localUri LIMIT 1")
    suspend fun findByLocalUri(localUri: String): SongEntity?

    @Query("SELECT * FROM songs WHERE sourceUrl = :sourceUrl LIMIT 1")
    suspend fun findBySourceUrl(sourceUrl: String): SongEntity?

    @Query("SELECT * FROM songs WHERE LOWER(title) = LOWER(:title) AND LOWER(artist) = LOWER(:artist) LIMIT 1")
    suspend fun findByTitleAndArtist(title: String, artist: String): SongEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSong(song: SongEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSongs(songs: List<SongEntity>): List<Long>

    @Update
    suspend fun updateSong(song: SongEntity)

    @Delete
    suspend fun deleteSong(song: SongEntity)

    @Query("DELETE FROM songs WHERE id = :songId")
    suspend fun deleteSongById(songId: Long)

    @Query("DELETE FROM songs WHERE localUri = :localUri")
    suspend fun deleteByLocalUri(localUri: String)

    @Query("DELETE FROM songs")
    suspend fun clearAll()

    @Query("UPDATE songs SET isFavorite = :isFavorite WHERE id = :songId")
    suspend fun setFavorite(songId: Long, isFavorite: Boolean)

    @Query("UPDATE songs SET playCount = playCount + 1, lastPlayedTimestamp = :timestamp WHERE id = :songId")
    suspend fun recordPlayback(songId: Long, timestamp: Long)
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun getAllPlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT COUNT(*) FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun getSongCountForPlaylist(playlistId: Long): Int

    @Query(
        """
        SELECT s.* FROM songs s
        INNER JOIN playlist_songs ps ON s.id = ps.songId
        WHERE ps.playlistId = :playlistId
        ORDER BY ps.addedAt DESC
        """
    )
    fun getSongsForPlaylist(playlistId: Long): Flow<List<SongEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun clearPlaylistSongs(playlistId: Long)

    @Query("DELETE FROM playlist_songs WHERE songId = :songId")
    suspend fun deleteRefsForSong(songId: Long)

    @Query("DELETE FROM playlist_songs")
    suspend fun clearAllPlaylistRefs()

    @Query("DELETE FROM playlists")
    suspend fun clearAllPlaylists()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addSongToPlaylist(ref: PlaylistSongCrossRef)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun removeSongFromPlaylist(playlistId: Long, songId: Long)
}

@Dao
interface FollowedArtistDao {
    @Query("SELECT * FROM followed_artists ORDER BY followedAt DESC")
    fun getAllFollowedArtists(): Flow<List<FollowedArtistEntity>>

    @Query("SELECT * FROM followed_artists ORDER BY followedAt DESC")
    suspend fun getAllFollowedArtistsOnce(): List<FollowedArtistEntity>

    @Query("SELECT * FROM followed_artists WHERE LOWER(artistName) = LOWER(:artistName) LIMIT 1")
    suspend fun findByName(artistName: String): FollowedArtistEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM followed_artists WHERE LOWER(artistName) = LOWER(:artistName))")
    fun isArtistFollowed(artistName: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertArtist(artist: FollowedArtistEntity)

    @Query("DELETE FROM followed_artists WHERE LOWER(artistName) = LOWER(:artistName)")
    suspend fun deleteArtist(artistName: String)

    @Query("UPDATE followed_artists SET avatarUrl = :avatarUrl WHERE LOWER(artistName) = LOWER(:artistName)")
    suspend fun updateAvatar(artistName: String, avatarUrl: String)

    @Query("DELETE FROM followed_artists")
    suspend fun clearAll()
}

@Dao
interface DeletedSongDao {
    @Query("SELECT * FROM deleted_songs ORDER BY deletedAt DESC")
    fun getAllDeleted(): Flow<List<DeletedSongEntity>>

    @Query("SELECT * FROM deleted_songs")
    suspend fun getAllDeletedOnce(): List<DeletedSongEntity>

    @Query("SELECT COUNT(*) FROM deleted_songs")
    fun getDeletedCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDeleted(entity: DeletedSongEntity)

    @Query("DELETE FROM deleted_songs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM deleted_songs")
    suspend fun clearAll()
}

@Database(
    entities = [
        SongEntity::class,
        PlaylistEntity::class,
        PlaylistSongCrossRef::class,
        FollowedArtistEntity::class,
        DeletedSongEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun songDao(): SongDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun followedArtistDao(): FollowedArtistDao
    abstract fun deletedSongDao(): DeletedSongDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "tunify_music_db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
