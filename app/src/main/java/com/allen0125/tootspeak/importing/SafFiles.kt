package com.allen0125.tootspeak.importing

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.net.toUri

/**
 * Storage Access Framework helpers. Folder trees are walked with direct `DocumentsContract`
 * queries, which is much faster than `DocumentFile.listFiles()` on large course folders.
 */
object SafFiles {

    /** Every file below a picked tree, with folder names from the root down. */
    fun listTree(context: Context, treeUri: Uri): Pair<String, List<SourceFile>> {
        val resolver = context.contentResolver
        val rootID = DocumentsContract.getTreeDocumentId(treeUri)
        val rootName = queryName(resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, rootID)) ?: ""
        val files = mutableListOf<SourceFile>()
        val stack = ArrayDeque<Pair<String, List<String>>>()
        stack.addLast(rootID to emptyList())
        while (stack.isNotEmpty()) {
            val (docID, path) = stack.removeLast()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docID)
            resolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2)
                    if (name.startsWith(".") || name == "__MACOSX") continue // hidden files, macOS zip debris
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        stack.addLast(id to path + name)
                    } else {
                        files += SourceFile(path + name, DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString())
                    }
                }
            }
        }
        return rootName to files
    }

    /** Files picked one by one; the folder is recovered from the document ID when the provider exposes it. */
    fun describe(context: Context, uris: List<Uri>): List<SourceFile> = uris.map { uri ->
        val name = queryName(context.contentResolver, uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "audio"
        SourceFile(parentFolders(uri) + name, uri.toString())
    }

    /** "primary:Music/NCE2/01.mp3" -> ["Music", "NCE2"] (external storage and Downloads providers). */
    private fun parentFolders(uri: Uri): List<String> = runCatching {
        val id = DocumentsContract.getDocumentId(uri)
        val path = id.substringAfter(':', "")
        if (path.isEmpty() || path.startsWith("/") && !path.contains('/')) emptyList() else path.split('/').filter { it.isNotEmpty() }.dropLast(1)
    }.getOrDefault(emptyList())

    fun queryName(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    fun readBytes(context: Context, ref: String, limit: Int = 4 * 1024 * 1024): ByteArray? = runCatching {
        context.contentResolver.openInputStream(ref.toUri())?.use { input ->
            val bytes = input.readBytes()
            if (bytes.size > limit) bytes.copyOf(limit) else bytes
        }
    }.getOrNull()
}
