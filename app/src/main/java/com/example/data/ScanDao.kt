package com.example.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ScanDao {
    @Transaction
    @Query("SELECT * FROM scan_documents ORDER BY updatedAt DESC")
    fun observeAllDocuments(): Flow<List<ScanDocumentWithPages>>

    @Transaction
    @Query("SELECT * FROM scan_documents WHERE id = :docId")
    fun observeDocumentById(docId: Long): Flow<ScanDocumentWithPages?>

    @Transaction
    @Query("SELECT * FROM scan_documents WHERE id = :docId")
    suspend fun getDocumentById(docId: Long): ScanDocumentWithPages?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDocument(doc: ScanDocumentEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPage(page: ScanPageEntity): Long

    @Update
    suspend fun updateDocument(doc: ScanDocumentEntity)

    @Update
    suspend fun updatePage(page: ScanPageEntity)

    @Query("DELETE FROM scan_documents WHERE id = :docId")
    suspend fun deleteDocumentById(docId: Long)

    @Query("DELETE FROM scan_pages WHERE id = :pageId")
    suspend fun deletePageById(pageId: Long)

    @Query("SELECT * FROM scan_pages WHERE documentId = :docId ORDER BY pageOrder ASC")
    suspend fun getPagesForDocument(docId: Long): List<ScanPageEntity>
}

@Database(
    entities = [ScanDocumentEntity::class, ScanPageEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun scanDao(): ScanDao
}
