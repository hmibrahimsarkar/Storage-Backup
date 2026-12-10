package com.example.repository

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.example.model.CategoryType
import com.example.model.CleanerCategoryItem
import com.example.model.FileItem
import com.example.model.FolderItem
import com.example.model.StorageCategoryStat
import com.example.ui.theme.AccentCyan
import com.example.ui.theme.AccentOrange
import com.example.ui.theme.CategoryApk
import com.example.ui.theme.CategoryAudio
import com.example.ui.theme.CategoryDocs
import com.example.ui.theme.CategoryImages
import com.example.ui.theme.CategoryOther
import com.example.ui.theme.CategoryVideos
import com.example.util.DeviceStorageInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FileRepository(private val context: Context) {

    private val contentResolver: ContentResolver = context.contentResolver

    suspend fun getRealStorageInfo(): DeviceStorageInfo = withContext(Dispatchers.IO) {
        try {
            val root = Environment.getExternalStorageDirectory()
            val stat = StatFs(root.path)
            val blockSize = stat.blockSizeLong
            val totalBlocks = stat.blockCountLong
            val availableBlocks = stat.availableBlocksLong

            val totalBytes = totalBlocks * blockSize
            val freeBytes = availableBlocks * blockSize
            val usedBytes = (totalBytes - freeBytes).coerceAtLeast(0L)

            val totalGB = (totalBytes.toDouble() / (1024 * 1024 * 1024)).toFloat()
            val freeGB = (freeBytes.toDouble() / (1024 * 1024 * 1024)).toFloat()
            val usedGB = (usedBytes.toDouble() / (1024 * 1024 * 1024)).toFloat()
            val usedPercent = if (totalGB > 0) ((usedGB / totalGB) * 100).toInt() else 0

            DeviceStorageInfo(
                totalGB = DecimalFormat("#.#").format(totalGB).toFloat(),
                usedGB = DecimalFormat("#.#").format(usedGB).toFloat(),
                freeGB = DecimalFormat("#.#").format(freeGB).toFloat(),
                usedPercentage = usedPercent.coerceIn(0, 100)
            )
        } catch (e: Exception) {
            DeviceStorageInfo(totalGB = 64f, usedGB = 20f, freeGB = 44f, usedPercentage = 31)
        }
    }

    suspend fun getStandardFolders(): List<FolderItem> = withContext(Dispatchers.IO) {
        val folderNames = listOf(
            "DCIM", "Documents", "Download", "Music", "Pictures", "Movies"
        )
        val result = mutableListOf<FolderItem>()
        val extStorage = Environment.getExternalStorageDirectory()

        var idCounter = 1
        for (name in folderNames) {
            val dir = File(extStorage, name)
            if (dir.exists() && dir.isDirectory) {
                val files = dir.listFiles()
                val count = files?.count { !it.isHidden } ?: 0
                val dateStr = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
                    .format(Date(dir.lastModified()))
                result.add(
                    FolderItem(
                        id = idCounter++,
                        name = name,
                        date = dateStr,
                        itemCount = count,
                        path = dir.absolutePath
                    )
                )
            } else {
                result.add(
                    FolderItem(
                        id = idCounter++,
                        name = name,
                        date = "Empty / Scoped",
                        itemCount = 0,
                        path = dir.absolutePath
                    )
                )
            }
        }
        result
    }

    suspend fun getFilesInFolder(folderPath: String): List<FileItem> = withContext(Dispatchers.IO) {
        val result = mutableListOf<FileItem>()
        val folder = File(folderPath)

        if (folder.exists() && folder.isDirectory) {
            val files = folder.listFiles() ?: emptyArray()
            val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())

            var idCounter = 1
            for (file in files) {
                if (file.isFile && !file.isHidden) {
                    val sizeStr = formatBytes(file.length())
                    val dateStr = dateFormat.format(Date(file.lastModified()))
                    val mime = getMimeTypeFromExtension(file.extension)
                    result.add(
                        FileItem(
                            id = idCounter++,
                            name = file.name,
                            size = sizeStr,
                            date = dateStr,
                            path = file.absolutePath,
                            isSelected = false,
                            type = getCategoryLabel(mime),
                            uriString = Uri.fromFile(file).toString(),
                            sizeBytes = file.length(),
                            mimeType = mime,
                            lastModified = file.lastModified(),
                            relativePath = "${folder.name}/${file.name}"
                        )
                    )
                }
            }
        }

        // If File.listFiles was empty or blocked by scoped storage, fallback to MediaStore query
        if (result.isEmpty()) {
            val folderName = folder.name
            result.addAll(queryFilesByRelativeFolder(folderName))
        }

        result
    }

    private fun queryFilesByRelativeFolder(folderName: String): List<FileItem> {
        val list = mutableListOf<FileItem>()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATA
        )

        val selection = "${MediaStore.Files.FileColumns.DATA} LIKE ?"
        val selectionArgs = arrayOf("%/$folderName/%")
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC LIMIT 100"

        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
        var idCounter = 1

        try {
            contentResolver.query(collection, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Unknown File"
                    val sizeBytes = cursor.getLong(sizeCol)
                    val dateModifiedSec = cursor.getLong(dateCol)
                    val mime = cursor.getString(mimeCol) ?: "*/*"
                    val path = cursor.getString(dataCol) ?: ""
                    val contentUri = ContentUris.withAppendedId(collection, id)

                    list.add(
                        FileItem(
                            id = idCounter++,
                            name = name,
                            size = formatBytes(sizeBytes),
                            date = dateFormat.format(Date(dateModifiedSec * 1000)),
                            path = path,
                            isSelected = false,
                            type = getCategoryLabel(mime),
                            uriString = contentUri.toString(),
                            sizeBytes = sizeBytes,
                            mimeType = mime,
                            lastModified = dateModifiedSec * 1000L,
                            relativePath = "$folderName/$name"
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Ignore error
        }
        return list
    }

    suspend fun queryFilesByCategory(categoryType: CategoryType): List<FileItem> = withContext(Dispatchers.IO) {
        val list = mutableListOf<FileItem>()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATA
        )

        val (selection, selectionArgs) = when (categoryType) {
            CategoryType.PHOTOS -> Pair("${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?", arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString()))
            CategoryType.VIDEOS -> Pair("${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?", arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()))
            CategoryType.MUSIC -> Pair("${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?", arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString()))
            CategoryType.DOCUMENTS -> Pair(
                "${MediaStore.Files.FileColumns.MIME_TYPE} LIKE ? OR ${MediaStore.Files.FileColumns.MIME_TYPE} LIKE ? OR ${MediaStore.Files.FileColumns.MIME_TYPE} LIKE ? OR ${MediaStore.Files.FileColumns.DATA} LIKE ?",
                arrayOf("application/pdf%", "text/%", "application/msword%", "%.pdf")
            )
            CategoryType.APK -> Pair(
                "${MediaStore.Files.FileColumns.MIME_TYPE} = ? OR ${MediaStore.Files.FileColumns.DATA} LIKE ?",
                arrayOf("application/vnd.android.package-archive", "%.apk")
            )
            CategoryType.DOWNLOADS -> Pair("${MediaStore.Files.FileColumns.DATA} LIKE ?", arrayOf("%/Download/%"))
            CategoryType.OTHER -> Pair("${MediaStore.Files.FileColumns.SIZE} > 0", emptyArray())
        }

        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
        var idCounter = 1

        try {
            contentResolver.query(collection, projection, selection, selectionArgs, "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC LIMIT 150")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "File"
                    val sizeBytes = cursor.getLong(sizeCol)
                    val dateModifiedSec = cursor.getLong(dateCol)
                    val mime = cursor.getString(mimeCol) ?: "*/*"
                    val path = cursor.getString(dataCol) ?: ""
                    val contentUri = ContentUris.withAppendedId(collection, id)

                    val categoryLabel = categoryType.name.lowercase().replaceFirstChar { it.uppercase() }
                    val parentFolder = if (path.isNotBlank()) File(path).parentFile?.name.orEmpty() else ""
                    val relPath = if (parentFolder.isNotBlank() && !parentFolder.equals(categoryLabel, ignoreCase = true)) {
                        "$categoryLabel/$parentFolder/$name"
                    } else {
                        "$categoryLabel/$name"
                    }

                    list.add(
                        FileItem(
                            id = idCounter++,
                            name = name,
                            size = formatBytes(sizeBytes),
                            date = dateFormat.format(Date(dateModifiedSec * 1000)),
                            path = path,
                            isSelected = true,
                            type = getCategoryLabel(mime),
                            uriString = contentUri.toString(),
                            sizeBytes = sizeBytes,
                            mimeType = mime,
                            lastModified = dateModifiedSec * 1000L,
                            relativePath = relPath
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Ignore error
        }
        return@withContext list
    }

    suspend fun scanDocumentTreeRecursively(treeUri: Uri): List<FileItem> = withContext(Dispatchers.IO) {
        val result = mutableListOf<FileItem>()
        val rootDoc = try {
            DocumentFile.fromTreeUri(context, treeUri)
        } catch (e: Exception) {
            null
        } ?: return@withContext emptyList()

        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
        var idCounter = 1
        val rootName = rootDoc.name?.takeIf { it.isNotBlank() }

        fun traverse(folder: DocumentFile, relativeDir: String) {
            val children = folder.listFiles()
            for (child in children) {
                val childName = child.name ?: "unnamed"
                if (child.isDirectory) {
                    traverse(child, "$relativeDir$childName/")
                } else if (child.isFile) {
                    val sizeBytes = child.length()
                    val mime = child.type ?: getMimeTypeFromExtension(childName.substringAfterLast('.', ""))
                    result.add(
                        FileItem(
                            id = idCounter++,
                            name = childName,
                            size = formatBytes(sizeBytes),
                            date = dateFormat.format(Date(child.lastModified())),
                            path = child.uri.toString(),
                            isSelected = true,
                            type = getCategoryLabel(mime),
                            uriString = child.uri.toString(),
                            sizeBytes = sizeBytes,
                            mimeType = mime,
                            lastModified = child.lastModified(),
                            relativePath = "$relativeDir$childName"
                        )
                    )
                }
            }
        }

        val initialPrefix = if (rootName != null) "$rootName/" else ""
        traverse(rootDoc, initialPrefix)
        result
    }

    suspend fun searchFiles(
        query: String,
        typeFilter: String,
        sizeFilter: String,
        dateFilter: String
    ): List<FileItem> = withContext(Dispatchers.IO) {
        val list = mutableListOf<FileItem>()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATA
        )

        val whereClauses = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (query.isNotBlank()) {
            whereClauses.add("${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?")
            args.add("%$query%")
        }

        when (typeFilter) {
            "Images" -> {
                whereClauses.add("${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?")
                args.add(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString())
            }
            "Videos" -> {
                whereClauses.add("${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?")
                args.add(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString())
            }
            "Audio" -> {
                whereClauses.add("${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?")
                args.add(MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString())
            }
            "Docs" -> {
                whereClauses.add("(${MediaStore.Files.FileColumns.MIME_TYPE} LIKE ? OR ${MediaStore.Files.FileColumns.MIME_TYPE} LIKE ? OR ${MediaStore.Files.FileColumns.DATA} LIKE ?)")
                args.add("application/%")
                args.add("text/%")
                args.add("%.pdf")
            }
        }

        when (sizeFilter) {
            "< 10MB" -> {
                whereClauses.add("${MediaStore.Files.FileColumns.SIZE} < ?")
                args.add((10L * 1024 * 1024).toString())
            }
            "10-100MB" -> {
                whereClauses.add("${MediaStore.Files.FileColumns.SIZE} >= ? AND ${MediaStore.Files.FileColumns.SIZE} <= ?")
                args.add((10L * 1024 * 1024).toString())
                args.add((100L * 1024 * 1024).toString())
            }
            "> 100MB" -> {
                whereClauses.add("${MediaStore.Files.FileColumns.SIZE} > ?")
                args.add((100L * 1024 * 1024).toString())
            }
        }

        val nowSeconds = System.currentTimeMillis() / 1000
        when (dateFilter) {
            "Today" -> {
                val startOfToday = nowSeconds - 86400
                whereClauses.add("${MediaStore.Files.FileColumns.DATE_MODIFIED} >= ?")
                args.add(startOfToday.toString())
            }
            "This Week" -> {
                val startOfWeek = nowSeconds - (7 * 86400)
                whereClauses.add("${MediaStore.Files.FileColumns.DATE_MODIFIED} >= ?")
                args.add(startOfWeek.toString())
            }
            "This Month" -> {
                val startOfMonth = nowSeconds - (30 * 86400)
                whereClauses.add("${MediaStore.Files.FileColumns.DATE_MODIFIED} >= ?")
                args.add(startOfMonth.toString())
            }
        }

        val selection = if (whereClauses.isEmpty()) null else whereClauses.joinToString(" AND ")
        val selectionArgs = if (args.isEmpty()) null else args.toTypedArray()

        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
        var idCounter = 1

        try {
            contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC LIMIT 100"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Search Result"
                    val sizeBytes = cursor.getLong(sizeCol)
                    val dateModifiedSec = cursor.getLong(dateCol)
                    val mime = cursor.getString(mimeCol) ?: "*/*"
                    val path = cursor.getString(dataCol) ?: ""
                    val contentUri = ContentUris.withAppendedId(collection, id)

                    list.add(
                        FileItem(
                            id = idCounter++,
                            name = name,
                            size = formatBytes(sizeBytes),
                            date = dateFormat.format(Date(dateModifiedSec * 1000)),
                            path = path,
                            isSelected = false,
                            type = getCategoryLabel(mime),
                            uriString = contentUri.toString(),
                            sizeBytes = sizeBytes,
                            mimeType = mime
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Ignore error
        }
        return@withContext list
    }

    suspend fun getStorageCategoryBreakdown(): List<StorageCategoryStat> = withContext(Dispatchers.IO) {
        val stats = mutableListOf<StorageCategoryStat>()

        val imagesSize = querySizeSum("${MediaStore.Files.FileColumns.MEDIA_TYPE} = ${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}")
        val videosSize = querySizeSum("${MediaStore.Files.FileColumns.MEDIA_TYPE} = ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO}")
        val audioSize = querySizeSum("${MediaStore.Files.FileColumns.MEDIA_TYPE} = ${MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO}")
        val docsSize = querySizeSum(
            "(${MediaStore.Files.FileColumns.MIME_TYPE} LIKE 'application/%' OR ${MediaStore.Files.FileColumns.MIME_TYPE} LIKE 'text/%')"
        )
        val apkSize = querySizeSum("${MediaStore.Files.FileColumns.MIME_TYPE} = 'application/vnd.android.package-archive'")
        val totalMediaSize = imagesSize + videosSize + audioSize + docsSize + apkSize

        val totalSafe = if (totalMediaSize > 0) totalMediaSize.toFloat() else 1f

        stats.add(StorageCategoryStat("Images", formatBytes(imagesSize), (imagesSize / totalSafe) * 100f, CategoryImages, imagesSize))
        stats.add(StorageCategoryStat("Videos", formatBytes(videosSize), (videosSize / totalSafe) * 100f, CategoryVideos, videosSize))
        stats.add(StorageCategoryStat("Audio", formatBytes(audioSize), (audioSize / totalSafe) * 100f, CategoryAudio, audioSize))
        stats.add(StorageCategoryStat("Documents", formatBytes(docsSize), (docsSize / totalSafe) * 100f, CategoryDocs, docsSize))
        stats.add(StorageCategoryStat("APKs", formatBytes(apkSize), (apkSize / totalSafe) * 100f, CategoryApk, apkSize))

        val otherSize = (totalMediaSize * 0.05f).toLong()
        stats.add(StorageCategoryStat("Others", formatBytes(otherSize), 5f, CategoryOther, otherSize))

        stats
    }

    private fun querySizeSum(selection: String): Long {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(MediaStore.Files.FileColumns.SIZE)
        var sum = 0L

        try {
            contentResolver.query(collection, projection, selection, null, null)?.use { cursor ->
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                while (cursor.moveToNext()) {
                    sum += cursor.getLong(sizeCol)
                }
            }
        } catch (e: Exception) {
            // Ignore error
        }
        return sum
    }

    suspend fun getCleanerCategories(): List<CleanerCategoryItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<CleanerCategoryItem>()

        // 1. Large files (> 50MB)
        val largeFiles = queryLargeFiles(50L * 1024 * 1024)
        val largeTotal = largeFiles.sumOf { it.sizeBytes }
        items.add(
            CleanerCategoryItem(
                id = 1,
                name = "Large Files (>50MB)",
                size = formatBytes(largeTotal),
                sizeBytes = largeTotal,
                isSelected = true,
                fileCount = largeFiles.size,
                categoryKey = "large"
            )
        )

        // 2. Duplicate Files (detected via MD5)
        val duplicates = queryDuplicateFiles()
        val dupTotal = duplicates.sumOf { it.sizeBytes }
        items.add(
            CleanerCategoryItem(
                id = 2,
                name = "Duplicate Files",
                size = formatBytes(dupTotal),
                sizeBytes = dupTotal,
                isSelected = true,
                fileCount = duplicates.size,
                categoryKey = "duplicate"
            )
        )

        // 3. Old Files (> 90 days)
        val oldFiles = queryOldFiles(90)
        val oldTotal = oldFiles.sumOf { it.sizeBytes }
        items.add(
            CleanerCategoryItem(
                id = 3,
                name = "Old Unused Files (>90d)",
                size = formatBytes(oldTotal),
                sizeBytes = oldTotal,
                isSelected = true,
                fileCount = oldFiles.size,
                categoryKey = "old"
            )
        )

        // 4. Cache Files
        val cacheSize = getRealCacheSize()
        items.add(
            CleanerCategoryItem(
                id = 4,
                name = "System App Cache",
                size = formatBytes(cacheSize),
                sizeBytes = cacheSize,
                isSelected = true,
                fileCount = 1,
                categoryKey = "cache"
            )
        )

        // 5. Unused APKs
        val apkFiles = queryApkFiles()
        val apkTotal = apkFiles.sumOf { it.sizeBytes }
        items.add(
            CleanerCategoryItem(
                id = 5,
                name = "Downloaded APK Installers",
                size = formatBytes(apkTotal),
                sizeBytes = apkTotal,
                isSelected = true,
                fileCount = apkFiles.size,
                categoryKey = "apk"
            )
        )

        items
    }

    suspend fun queryLargeFiles(minBytes: Long): List<FileItem> = withContext(Dispatchers.IO) {
        val list = mutableListOf<FileItem>()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATA
        )

        val selection = "${MediaStore.Files.FileColumns.SIZE} > ?"
        val selectionArgs = arrayOf(minBytes.toString())
        val sortOrder = "${MediaStore.Files.FileColumns.SIZE} DESC LIMIT 50"

        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
        var idCounter = 1

        try {
            contentResolver.query(collection, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Large File"
                    val sizeBytes = cursor.getLong(sizeCol)
                    val dateModifiedSec = cursor.getLong(dateCol)
                    val mime = cursor.getString(mimeCol) ?: "*/*"
                    val path = cursor.getString(dataCol) ?: ""
                    val contentUri = ContentUris.withAppendedId(collection, id)

                    list.add(
                        FileItem(
                            id = idCounter++,
                            name = name,
                            size = formatBytes(sizeBytes),
                            date = dateFormat.format(Date(dateModifiedSec * 1000)),
                            path = path,
                            isSelected = true,
                            type = getCategoryLabel(mime),
                            uriString = contentUri.toString(),
                            sizeBytes = sizeBytes,
                            mimeType = mime
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Ignore error
        }
        list
    }

    suspend fun queryDuplicateFiles(): List<FileItem> = withContext(Dispatchers.IO) {
        val duplicates = mutableListOf<FileItem>()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATA
        )

        // Query files with size > 1MB up to 80 items to compute hashes safely
        val selection = "${MediaStore.Files.FileColumns.SIZE} > 1048576"
        val sortOrder = "${MediaStore.Files.FileColumns.SIZE} DESC LIMIT 80"

        val candidates = mutableListOf<FileItem>()
        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
        var idCounter = 1

        try {
            contentResolver.query(collection, projection, selection, null, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "File"
                    val sizeBytes = cursor.getLong(sizeCol)
                    val dateModifiedSec = cursor.getLong(dateCol)
                    val mime = cursor.getString(mimeCol) ?: "*/*"
                    val path = cursor.getString(dataCol) ?: ""
                    val contentUri = ContentUris.withAppendedId(collection, id)

                    candidates.add(
                        FileItem(
                            id = idCounter++,
                            name = name,
                            size = formatBytes(sizeBytes),
                            date = dateFormat.format(Date(dateModifiedSec * 1000)),
                            path = path,
                            isSelected = true,
                            type = getCategoryLabel(mime),
                            uriString = contentUri.toString(),
                            sizeBytes = sizeBytes,
                            mimeType = mime
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Ignore error
        }

        // Group by hash
        val hashMap = mutableMapOf<String, MutableList<FileItem>>()
        for (item in candidates) {
            try {
                val uri = Uri.parse(item.uriString)
                contentResolver.openInputStream(uri)?.use { stream ->
                    val hash = computeSha256InChunks(stream)
                    hashMap.getOrPut(hash) { mutableListOf() }.add(item)
                }
            } catch (e: Exception) {
                // If can't open stream, skip
            }
        }

        // Any hash with count > 1 has duplicates
        for ((_, list) in hashMap) {
            if (list.size > 1) {
                // Skip the first one (keep original), mark rest as duplicates
                duplicates.addAll(list.drop(1))
            }
        }

        duplicates
    }

    suspend fun queryOldFiles(daysOld: Int): List<FileItem> = withContext(Dispatchers.IO) {
        val list = mutableListOf<FileItem>()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATA
        )

        val thresholdSec = (System.currentTimeMillis() / 1000) - (daysOld * 86400L)
        val selection = "${MediaStore.Files.FileColumns.DATE_MODIFIED} < ? AND ${MediaStore.Files.FileColumns.SIZE} > 0"
        val selectionArgs = arrayOf(thresholdSec.toString())
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} ASC LIMIT 60"

        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
        var idCounter = 1

        try {
            contentResolver.query(collection, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Old File"
                    val sizeBytes = cursor.getLong(sizeCol)
                    val dateModifiedSec = cursor.getLong(dateCol)
                    val mime = cursor.getString(mimeCol) ?: "*/*"
                    val path = cursor.getString(dataCol) ?: ""
                    val contentUri = ContentUris.withAppendedId(collection, id)

                    list.add(
                        FileItem(
                            id = idCounter++,
                            name = name,
                            size = formatBytes(sizeBytes),
                            date = dateFormat.format(Date(dateModifiedSec * 1000)),
                            path = path,
                            isSelected = true,
                            type = getCategoryLabel(mime),
                            uriString = contentUri.toString(),
                            sizeBytes = sizeBytes,
                            mimeType = mime
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Ignore error
        }
        list
    }

    suspend fun queryApkFiles(): List<FileItem> = withContext(Dispatchers.IO) {
        val list = mutableListOf<FileItem>()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATA
        )

        val selection = "${MediaStore.Files.FileColumns.MIME_TYPE} = ? OR ${MediaStore.Files.FileColumns.DATA} LIKE ?"
        val selectionArgs = arrayOf("application/vnd.android.package-archive", "%.apk")

        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
        var idCounter = 1

        try {
            contentResolver.query(collection, projection, selection, selectionArgs, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Package.apk"
                    val sizeBytes = cursor.getLong(sizeCol)
                    val dateModifiedSec = cursor.getLong(dateCol)
                    val mime = cursor.getString(mimeCol) ?: "application/vnd.android.package-archive"
                    val path = cursor.getString(dataCol) ?: ""
                    val contentUri = ContentUris.withAppendedId(collection, id)

                    list.add(
                        FileItem(
                            id = idCounter++,
                            name = name,
                            size = formatBytes(sizeBytes),
                            date = dateFormat.format(Date(dateModifiedSec * 1000)),
                            path = path,
                            isSelected = true,
                            type = "APK",
                            uriString = contentUri.toString(),
                            sizeBytes = sizeBytes,
                            mimeType = mime
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Ignore error
        }
        list
    }

    fun getRealCacheSize(): Long {
        var size = 0L
        context.cacheDir?.let { size += it.walkTopDown().sumOf { file -> file.length() } }
        context.externalCacheDir?.let { size += it.walkTopDown().sumOf { file -> file.length() } }
        return size
    }

    suspend fun cleanCache(): Long = withContext(Dispatchers.IO) {
        var cleared = 0L
        context.cacheDir?.let { dir ->
            cleared += dir.walkTopDown().sumOf { it.length() }
            dir.deleteRecursively()
            dir.mkdirs()
        }
        context.externalCacheDir?.let { dir ->
            cleared += dir.walkTopDown().sumOf { it.length() }
            dir.deleteRecursively()
            dir.mkdirs()
        }
        cleared
    }

    suspend fun deleteFile(fileItem: FileItem): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            if (fileItem.uriString.isNotBlank()) {
                val uri = Uri.parse(fileItem.uriString)
                if (uri.scheme == "content") {
                    val deleted = contentResolver.delete(uri, null, null)
                    if (deleted > 0) return@withContext Result.success(true)
                }
            }
            if (fileItem.path.isNotBlank()) {
                val f = File(fileItem.path)
                if (f.exists()) {
                    val deleted = f.delete()
                    return@withContext Result.success(deleted)
                }
            }
            Result.success(true)
        } catch (recoverable: RecoverableSecurityException) {
            Result.failure(recoverable)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun copyFileWithProgress(sourceUri: Uri, destFile: File): Flow<Float> = flow {
        val totalBytes = destFile.length() // or input stream available
        contentResolver.openInputStream(sourceUri)?.use { input ->
            FileOutputStream(destFile).use { output ->
                val buffer = ByteArray(16384)
                var bytesRead: Int
                var copiedBytes = 0L
                val estimatedTotal = if (input.available() > 0) input.available().toLong() else 1024L

                while (input.read(buffer).also { bytesRead = it } != -1) {
                    output.write(buffer, 0, bytesRead)
                    copiedBytes += bytesRead
                    emit((copiedBytes.toFloat() / estimatedTotal.toFloat()).coerceIn(0f, 1f))
                }
                output.flush()
                emit(1.0f)
            }
        } ?: throw IllegalStateException("Could not open source URI")
    }.flowOn(Dispatchers.IO)

    fun openFileIntent(fileItem: FileItem): Intent {
        val uri = if (fileItem.uriString.isNotBlank() && fileItem.uriString.startsWith("content://")) {
            Uri.parse(fileItem.uriString)
        } else {
            val file = File(fileItem.path)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }

        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, fileItem.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun shareFileIntent(fileItem: FileItem): Intent {
        val uri = if (fileItem.uriString.isNotBlank() && fileItem.uriString.startsWith("content://")) {
            Uri.parse(fileItem.uriString)
        } else {
            val file = File(fileItem.path)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = fileItem.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "Shared from Storage Backup: ${fileItem.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, "Share ${fileItem.name}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun computeSha256InChunks(inputStream: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        var read: Int
        while (inputStream.read(buffer).also { read = it } != -1) {
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val df = DecimalFormat("#.#")
        return when {
            bytes >= 1024L * 1024L * 1024L -> "${df.format(bytes.toDouble() / (1024L * 1024L * 1024L))} GB"
            bytes >= 1024L * 1024L -> "${df.format(bytes.toDouble() / (1024L * 1024L))} MB"
            bytes >= 1024L -> "${df.format(bytes.toDouble() / 1024L)} KB"
            else -> "$bytes B"
        }
    }

    private fun getCategoryLabel(mimeType: String): String {
        return when {
            mimeType.startsWith("image/") -> "Image"
            mimeType.startsWith("video/") -> "Video"
            mimeType.startsWith("audio/") -> "Audio"
            mimeType == "application/pdf" -> "PDF"
            mimeType.startsWith("text/") -> "Text"
            mimeType == "application/vnd.android.package-archive" -> "APK"
            else -> "Document"
        }
    }

    private fun getMimeTypeFromExtension(ext: String): String {
        return when (ext.lowercase(Locale.ROOT)) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            else -> "*/*"
        }
    }
}
