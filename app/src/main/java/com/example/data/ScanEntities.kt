package com.example.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "scan_documents")
data class ScanDocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val primaryFormat: String, // "PDF", "JPEG", "PNG"
    val sourceType: String, // "USB" or "IMPORT"
    val dpi: Int,
    val colorMode: String, // "Color", "Grayscale", "B&W Text"
    val pageCount: Int,
    val totalSizeBytes: Long,
    val thumbnailPath: String,
)

@Entity(
    tableName = "scan_pages",
    foreignKeys = [
        ForeignKey(
            entity = ScanDocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("documentId")],
)
data class ScanPageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val pageOrder: Int,
    val filePath: String,
    val widthPx: Int,
    val heightPx: Int,
    val sizeBytes: Long,
    val filterMode: String = "ORIGINAL",
)

data class ScanDocumentWithPages(
    @Embedded val document: ScanDocumentEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "documentId",
    )
    val pages: List<ScanPageEntity>,
) {
    val sortedPages: List<ScanPageEntity> get() = pages.sortedBy { it.pageOrder }
}

enum class PageFilterMode(val label: String) {
    ORIGINAL("Original"),
    AUTO_ENHANCE("Clean Doc"),
    GRAYSCALE("Grayscale"),
    BW_TEXT("B&W Crisp"),
}
