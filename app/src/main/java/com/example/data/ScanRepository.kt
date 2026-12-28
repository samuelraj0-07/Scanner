package com.example.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.usb.ColorMode
import com.example.usb.OutputFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class ScanRepository(
    private val context: Context,
    private val dao: ScanDao,
) {
    private val scansDir: File by lazy {
        File(context.filesDir, "scans").apply { mkdirs() }
    }
    private val exportsDir: File by lazy {
        File(context.cacheDir, "exports").apply { mkdirs() }
    }

    val allDocuments: Flow<List<ScanDocumentWithPages>> = dao.observeAllDocuments()

    fun observeDocument(docId: Long): Flow<ScanDocumentWithPages?> = dao.observeDocumentById(docId)

    suspend fun saveScannedImageBytes(
        imageBytes: ByteArray,
        colorMode: ColorMode,
        dpi: Int,
        outputFormat: OutputFormat,
        jpegQuality: Int,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val rawBitmap = ImageProcessor.decodeFromBytes(imageBytes, maxDimensionPx = 3000)
                ?: throw IllegalStateException("Could not decode image stream returned by scanner")
            val filter = when (colorMode) {
                ColorMode.BLACK_AND_WHITE -> PageFilterMode.BW_TEXT
                ColorMode.GRAYSCALE -> PageFilterMode.GRAYSCALE
                ColorMode.COLOR -> PageFilterMode.ORIGINAL
            }
            val finalBitmap = if (filter != PageFilterMode.ORIGINAL) {
                ImageProcessor.transformPage(rawBitmap, filterMode = filter).also {
                    if (it !== rawBitmap) rawBitmap.recycle()
                }
            } else {
                rawBitmap
            }

            val ext = if (outputFormat == OutputFormat.PNG) "png" else "jpg"
            val pageFile = File(scansDir, "scan_${UUID.randomUUID()}.$ext")
            ImageProcessor.writeBitmap(
                finalBitmap,
                pageFile,
                format = if (outputFormat == OutputFormat.PNG) "PNG" else "JPEG",
                quality = jpegQuality,
            )
            val width = finalBitmap.width
            val height = finalBitmap.height
            finalBitmap.recycle()

            val stamp = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())
            val docId = dao.insertDocument(
                ScanDocumentEntity(
                    title = "Scan $stamp",
                    primaryFormat = outputFormat.label,
                    sourceType = "USB",
                    dpi = dpi,
                    colorMode = colorMode.label,
                    pageCount = 1,
                    totalSizeBytes = pageFile.length(),
                    thumbnailPath = pageFile.absolutePath,
                )
            )
            dao.insertPage(
                ScanPageEntity(
                    documentId = docId,
                    pageOrder = 0,
                    filePath = pageFile.absolutePath,
                    widthPx = width,
                    heightPx = height,
                    sizeBytes = pageFile.length(),
                    filterMode = filter.name,
                )
            )
            docId
        }
    }

    suspend fun importImageUri(
        uri: Uri,
        targetDocumentId: Long? = null,
        outputFormat: OutputFormat = OutputFormat.PDF,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Could not read selected image")
            val bitmap = ImageProcessor.decodeFromBytes(bytes, maxDimensionPx = 2800)
                ?: throw IllegalStateException("Unsupported image format")
            val ext = if (outputFormat == OutputFormat.PNG) "png" else "jpg"
            val pageFile = File(scansDir, "imp_${UUID.randomUUID()}.$ext")
            ImageProcessor.writeBitmap(bitmap, pageFile, format = if (ext == "png") "PNG" else "JPEG", quality = 90)
            val w = bitmap.width
            val h = bitmap.height
            bitmap.recycle()

            if (targetDocumentId != null) {
                val existing = dao.getDocumentById(targetDocumentId)
                    ?: throw IllegalStateException("Document not found")
                val nextOrder = (existing.pages.maxOfOrNull { it.pageOrder } ?: -1) + 1
                dao.insertPage(
                    ScanPageEntity(
                        documentId = targetDocumentId,
                        pageOrder = nextOrder,
                        filePath = pageFile.absolutePath,
                        widthPx = w,
                        heightPx = h,
                        sizeBytes = pageFile.length(),
                    )
                )
                refreshDocumentMeta(targetDocumentId)
                targetDocumentId
            } else {
                val stamp = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())
                val docId = dao.insertDocument(
                    ScanDocumentEntity(
                        title = "Document $stamp",
                        primaryFormat = outputFormat.label,
                        sourceType = "IMPORT",
                        dpi = 300,
                        colorMode = ColorMode.COLOR.label,
                        pageCount = 1,
                        totalSizeBytes = pageFile.length(),
                        thumbnailPath = pageFile.absolutePath,
                    )
                )
                dao.insertPage(
                    ScanPageEntity(
                        documentId = docId,
                        pageOrder = 0,
                        filePath = pageFile.absolutePath,
                        widthPx = w,
                        heightPx = h,
                        sizeBytes = pageFile.length(),
                    )
                )
                docId
            }
        }
    }

    suspend fun enhancePage(
        page: ScanPageEntity,
        rotationDegrees: Float,
        brightnessOffset: Float,
        contrastScale: Float,
        filterMode: PageFilterMode,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val src = ImageProcessor.decodeSampledBitmap(page.filePath, maxDimensionPx = 2800)
                ?: throw IllegalStateException("Page file missing on disk")
            val transformed = ImageProcessor.transformPage(
                source = src,
                rotationDegrees = rotationDegrees,
                brightnessOffset = brightnessOffset,
                contrastScale = contrastScale,
                filterMode = filterMode,
            )
            if (transformed !== src) src.recycle()

            val destFile = File(page.filePath)
            val isPng = destFile.extension.equals("png", ignoreCase = true)
            ImageProcessor.writeBitmap(transformed, destFile, if (isPng) "PNG" else "JPEG", 92)
            val newW = transformed.width
            val newH = transformed.height
            transformed.recycle()

            dao.updatePage(
                page.copy(
                    widthPx = newW,
                    heightPx = newH,
                    sizeBytes = destFile.length(),
                    filterMode = filterMode.name,
                )
            )
            refreshDocumentMeta(page.documentId)
        }
    }

    suspend fun renameDocument(docId: Long, newTitle: String) = withContext(Dispatchers.IO) {
        val cleaned = newTitle.trim().take(60)
        if (cleaned.isEmpty()) return@withContext
        val existing = dao.getDocumentById(docId)?.document ?: return@withContext
        dao.updateDocument(existing.copy(title = cleaned, updatedAt = System.currentTimeMillis()))
    }

    suspend fun deletePage(page: ScanPageEntity) = withContext(Dispatchers.IO) {
        runCatching { File(page.filePath).delete() }
        dao.deletePageById(page.id)
        val remaining = dao.getPagesForDocument(page.documentId)
        if (remaining.isEmpty()) {
            dao.deleteDocumentById(page.documentId)
        } else {
            remaining.sortedBy { it.pageOrder }.forEachIndexed { idx, p ->
                if (p.pageOrder != idx) dao.updatePage(p.copy(pageOrder = idx))
            }
            refreshDocumentMeta(page.documentId)
        }
    }

    suspend fun deleteDocument(docWithPages: ScanDocumentWithPages) = withContext(Dispatchers.IO) {
        docWithPages.pages.forEach { runCatching { File(it.filePath).delete() } }
        dao.deleteDocumentById(docWithPages.document.id)
    }

    suspend fun exportPdfToCache(docWithPages: ScanDocumentWithPages): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safeName = sanitizeFileName(docWithPages.document.title)
                val outFile = File(exportsDir, "$safeName.pdf")
                ImageProcessor.buildPdfFromPages(docWithPages.sortedPages.map { it.filePath }, outFile)
                outFile
            }
        }

    suspend fun saveDocumentToDevice(
        docWithPages: ScanDocumentWithPages,
        asPdf: Boolean,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = sanitizeFileName(docWithPages.document.title)
            if (asPdf) {
                val pdfFile = exportPdfToCache(docWithPages).getOrThrow()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, "$safeName.pdf")
                        put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/DeskScanUSB")
                    }
                    val uri = context.contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
                        ?: throw IllegalStateException("MediaStore rejected PDF creation")
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        pdfFile.inputStream().use { it.copyTo(out) }
                    }
                    "Documents/DeskScanUSB/$safeName.pdf"
                } else {
                    val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "DeskScanUSB").apply { mkdirs() }
                    val target = File(dir, "$safeName.pdf")
                    pdfFile.copyTo(target, overwrite = true)
                    target.absolutePath
                }
            } else {
                val pages = docWithPages.sortedPages
                if (pages.isEmpty()) throw IllegalStateException("No pages to save")
                pages.forEachIndexed { idx, p ->
                    val src = File(p.filePath)
                    val suffix = if (pages.size > 1) "_p${idx + 1}" else ""
                    val ext = if (src.extension.equals("png", ignoreCase = true)) "png" else "jpg"
                    val mime = if (ext == "png") "image/png" else "image/jpeg"
                    val display = "$safeName$suffix.$ext"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Images.Media.DISPLAY_NAME, display)
                            put(MediaStore.Images.Media.MIME_TYPE, mime)
                            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/DeskScanUSB")
                        }
                        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                            ?: throw IllegalStateException("MediaStore rejected image creation")
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            src.inputStream().use { it.copyTo(out) }
                        }
                    } else {
                        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "DeskScanUSB").apply { mkdirs() }
                        src.copyTo(File(dir, display), overwrite = true)
                    }
                }
                "Pictures/DeskScanUSB/${pages.size} image(s)"
            }
        }
    }

    suspend fun createShareIntent(docWithPages: ScanDocumentWithPages, asPdf: Boolean): Result<Intent> =
        withContext(Dispatchers.IO) {
            runCatching {
                val authority = "${context.packageName}.fileprovider"
                if (asPdf || docWithPages.pages.size > 1) {
                    val pdfFile = exportPdfToCache(docWithPages).getOrThrow()
                    val uri = FileProvider.getUriForFile(context, authority, pdfFile)
                    Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, docWithPages.document.title)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                } else {
                    val pageFile = File(docWithPages.sortedPages.first().filePath)
                    val uri = FileProvider.getUriForFile(context, authority, pageFile)
                    val mime = if (pageFile.extension.equals("png", ignoreCase = true)) "image/png" else "image/jpeg"
                    Intent(Intent.ACTION_SEND).apply {
                        type = mime
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, docWithPages.document.title)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
            }
        }

    private suspend fun refreshDocumentMeta(docId: Long) {
        val doc = dao.getDocumentById(docId)?.document ?: return
        val pages = dao.getPagesForDocument(docId).sortedBy { it.pageOrder }
        val total = pages.sumOf { it.sizeBytes }
        val thumb = pages.firstOrNull()?.filePath ?: ""
        dao.updateDocument(
            doc.copy(
                pageCount = pages.size,
                totalSizeBytes = total,
                thumbnailPath = thumb,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9._-]+"), "_").trim('_').ifEmpty { "DeskScan_Doc" }
    }
}
