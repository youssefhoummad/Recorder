package app.recorder.audio

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/** Copies a file into a folder chosen with the system folder picker (Storage Access Framework). */
object FolderExport {
    fun copy(context: Context, tree: Uri, file: File, mime: String): Boolean {
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(resolver, parent, mime, file.name) ?: return false
        resolver.openOutputStream(doc)?.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } } ?: return false
        return true
    }

    fun displayName(tree: Uri): String =
        Uri.decode(DocumentsContract.getTreeDocumentId(tree)).substringAfter(':').ifEmpty { "/" }
}
