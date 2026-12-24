package com.backup.source

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.io.File

/**
 * 1) النسخة الأولى: ملفات TXT تُرفع كقطع نصية إلى Firestore تحت users/{uid}/...
 * 2) عند عدم توفر الإنترنت: يلتقط التغييرات الجديدة فوراً ويحفظها محلياً في طابور دائم.
 * 3) فور عودة الإنترنت أو أثناء الاتصال: يرفع الطابور والتحديثات الجديدة فوراً إلى Firestore.
 */
object Sync {
    private const val CHUNK_CHARS = 200_000
    private const val QUEUE_FILE = "pending_updates.tsv"
    private val syncMutex = Mutex()

    private data class QueuedEntry(
        val uid: String,
        val epoch: Long,
        val section: String,
        val ts: Long,
        val docId: String,
        val line: String
    )

    private fun firestore(): FirebaseFirestore =
        FirebaseFirestore.getInstance(BuildConfig.FIRESTORE_DB_ID)

    private fun title(s: String) = when (s) { SMS -> "الرسائل"; CALLS -> "سجل المكالمات"; else -> "جهات الاتصال" }

    private fun safeIdPart(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifEmpty { "0" }.take(64)

    fun isNetworkAvailable(c: Context): Boolean {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun queueFile(c: Context): File = File(c.filesDir, QUEUE_FILE)

    private fun sanitizeField(raw: String): String =
        raw.replace("\t", " ").replace("\r", " ").replace("\n", " ")

    private fun readQueue(c: Context): MutableList<QueuedEntry> {
        val f = queueFile(c)
        if (!f.exists()) return ArrayList()
        val out = ArrayList<QueuedEntry>()
        try {
            f.useLines(Charsets.UTF_8) { lines ->
                for (l in lines) {
                    if (l.isBlank()) continue
                    val p = l.split('\t', limit = 6)
                    if (p.size == 6) {
                        val epoch = p[1].toLongOrNull() ?: continue
                        val ts = p[3].toLongOrNull() ?: 0L
                        out.add(QueuedEntry(p[0], epoch, p[2], ts, p[4], p[5]))
                    }
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun writeQueue(c: Context, entries: List<QueuedEntry>) {
        val f = queueFile(c)
        if (entries.isEmpty()) {
            if (f.exists()) f.delete()
            return
        }
        val tmp = File(c.filesDir, "$QUEUE_FILE.tmp")
        tmp.bufferedWriter(Charsets.UTF_8).use { w ->
            for (e in entries) {
                w.append(sanitizeField(e.uid)).append('\t')
                    .append(e.epoch.toString()).append('\t')
                    .append(sanitizeField(e.section)).append('\t')
                    .append(e.ts.toString()).append('\t')
                    .append(sanitizeField(e.docId)).append('\t')
                    .append(sanitizeField(e.line)).append('\n')
            }
        }
        if (!tmp.renameTo(f)) {
            tmp.copyTo(f, overwrite = true)
            tmp.delete()
        }
    }

    /** يلتقط البيانات الجديدة فوراً في الطابور المحلي حتى بدون إنترنت. */
    suspend fun captureLocally(c: Context) {
        syncMutex.withLock {
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
            val p = c.getSharedPreferences("sync", Context.MODE_PRIVATE)
            val permitted = SECTIONS.filter { DeviceReader.hasPerm(c, it) }
            if (permitted.isEmpty()) return
            val epoch = p.getLong("${uid}_epoch", 0L)
            if (epoch <= 0L) return
            captureDeltaLocked(c, uid, p, epoch, permitted)
        }
    }

    /** يلتقط البيانات الجديدة ثم يرفع كل المعلّق فوراً إذا كان الإنترنت متصلاً. */
    suspend fun run(c: Context) {
        syncMutex.withLock {
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
            val p = c.getSharedPreferences("sync", Context.MODE_PRIVATE)
            val permitted = SECTIONS.filter { DeviceReader.hasPerm(c, it) }
            if (permitted.isEmpty()) {
                AuthHelper.setLastError(c, null)
                return
            }
            val inited = p.getStringSet("${uid}_inits", emptySet()) ?: emptySet()
            val needsInit = p.getLong("${uid}_epoch", 0L) == 0L || permitted.any { it !in inited }
            if (needsInit) {
                if (!isNetworkAvailable(c)) return
                initial(c, uid, p, permitted)
            }
            val epoch = p.getLong("${uid}_epoch", 0L)
            if (epoch > 0L) {
                captureDeltaLocked(c, uid, p, epoch, permitted)
                if (isNetworkAvailable(c)) {
                    flushQueueLocked(c, uid, epoch)
                    p.edit().putLong("last_ok", System.currentTimeMillis()).apply()
                }
            }
            AuthHelper.setLastError(c, null)
        }
    }

    private fun captureDeltaLocked(
        c: Context,
        uid: String,
        p: SharedPreferences,
        epoch: Long,
        permitted: List<String>
    ) {
        val queue = readQueue(c)
        val seenIds = HashSet<String>(queue.size)
        for (e in queue) {
            if (e.uid == uid) seenIds.add(e.docId)
        }
        var changed = false
        val now = System.currentTimeMillis()

        for (s in permitted) {
            val doneKey = "${uid}_done_$s"
            val lastKey = "${uid}_last_$s"
            var smsDelta: MessagesDelta? = null
            val todo: List<Item> = when (s) {
                CONTACTS -> {
                    val done = p.getStringSet(doneKey, emptySet()) ?: emptySet()
                    DeviceReader.read(c, s, 0L).filter { it.id !in done }
                }
                SMS -> {
                    val lastSmsId = p.getLong("${uid}_last_sms", 0L)
                    val lastSmsDate = if (p.contains("${uid}_last_date_sms")) {
                        p.getLong("${uid}_last_date_sms", 0L)
                    } else {
                        (now - 3_600_000L).coerceAtLeast(0L)
                    }
                    val lastMmsId = p.getLong("${uid}_last_mms", 0L)
                    val lastMmsDate = if (p.contains("${uid}_last_date_mms")) {
                        p.getLong("${uid}_last_date_mms", 0L)
                    } else {
                        (now - 86_400_000L).coerceAtLeast(0L)
                    }
                    DeviceReader.readMessages(c, lastSmsId, lastSmsDate, lastMmsId, lastMmsDate).also {
                        smsDelta = it
                    }.items
                }
                else -> DeviceReader.read(c, s, p.getLong(lastKey, 0L))
            }

            if (todo.isNotEmpty()) {
                for (item in todo) {
                    val docId = "${epoch}_${s}_${safeIdPart(item.id)}".take(128)
                    if (seenIds.add(docId)) {
                        val ts = if (item.date > 0L) item.date else now
                        queue.add(
                            QueuedEntry(
                                uid = uid,
                                epoch = epoch,
                                section = s,
                                ts = ts,
                                docId = docId,
                                line = item.line.take(4096)
                            )
                        )
                        changed = true
                    }
                }
            }

            if (changed) {
                writeQueue(c, queue)
                changed = false
            }

            when (s) {
                CONTACTS -> if (todo.isNotEmpty()) {
                    val done = HashSet(p.getStringSet(doneKey, emptySet()) ?: emptySet())
                    done.addAll(todo.map { it.id })
                    p.edit().putStringSet(doneKey, done).apply()
                }
                SMS -> smsDelta?.let { d ->
                    p.edit()
                        .putLong("${uid}_last_sms", d.maxSmsId)
                        .putLong("${uid}_last_date_sms", d.maxSmsDate)
                        .putLong("${uid}_last_mms", d.maxMmsId)
                        .putLong("${uid}_last_date_mms", d.maxMmsDate)
                        .apply()
                }
                else -> if (todo.isNotEmpty()) {
                    p.edit().putLong(lastKey, todo.maxOf { it.sortKey }).apply()
                }
            }
        }
    }

    private suspend fun flushQueueLocked(c: Context, uid: String, activeEpoch: Long) {
        val allEntries = readQueue(c)
        if (allEntries.isEmpty()) return

        val remaining = allEntries.filter { it.uid != uid || it.epoch != activeEpoch }.toMutableList()
        val toUpload = allEntries.filter { it.uid == uid && it.epoch == activeEpoch }
        if (toUpload.isEmpty()) {
            if (remaining.size != allEntries.size) writeQueue(c, remaining)
            return
        }

        val db = firestore()
        val col = db.collection("users").document(uid).collection("updates")
        val chunks = toUpload.chunked(400)

        for ((chunkIdx, chunk) in chunks.withIndex()) {
            val batch = db.batch()
            for (item in chunk) {
                val doc = hashMapOf<String, Any>(
                    "uid" to uid,
                    "epoch" to item.epoch,
                    "section" to item.section,
                    "line" to item.line.take(4096),
                    "ts" to item.ts,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                batch.set(col.document(item.docId), doc)
            }

            try {
                batch.commit().await()
            } catch (e: Exception) {
                val isPermissionDenied = e is FirebaseFirestoreException &&
                    e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                if (!isPermissionDenied) {
                    val unuploaded = chunks.drop(chunkIdx).flatten()
                    writeQueue(c, remaining + unuploaded)
                    throw e
                }
                // If any doc in the batch already existed on server (allow update: if false),
                // upload individually and skip docs that already exist.
                for ((itemIdx, item) in chunk.withIndex()) {
                    try {
                        val doc = hashMapOf<String, Any>(
                            "uid" to uid,
                            "epoch" to item.epoch,
                            "section" to item.section,
                            "line" to item.line.take(4096),
                            "ts" to item.ts,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                        col.document(item.docId).set(doc).await()
                    } catch (singleErr: Exception) {
                        val singleDenied = singleErr is FirebaseFirestoreException &&
                            singleErr.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                        val alreadyExists = if (singleDenied) {
                            try {
                                col.document(item.docId).get().await().exists()
                            } catch (_: Exception) {
                                false
                            }
                        } else {
                            false
                        }
                        if (!alreadyExists) {
                            val unuploaded = chunk.drop(itemIdx) + chunks.drop(chunkIdx + 1).flatten()
                            writeQueue(c, remaining + unuploaded)
                            throw singleErr
                        }
                    }
                }
            }

            val unuploadedAfterChunk = chunks.drop(chunkIdx + 1).flatten()
            writeQueue(c, remaining + unuploadedAfterChunk)
        }
    }

    private suspend fun initial(c: Context, uid: String, p: SharedPreferences, permitted: List<String>) {
        val prevEpoch = p.getLong("${uid}_epoch", 0L)
        val epoch = (prevEpoch + 1L).coerceIn(1L, 1_000_000L)
        val db = firestore()
        val files = db.collection("users").document(uid).collection("files")
        val edit = p.edit()
        val parts = HashMap<String, Long>()
        for (s in SECTIONS) {
            var idx = 0
            val sb = StringBuilder("# ${title(s)} - نسخة أولى بتاريخ ${DeviceReader.stamp(System.currentTimeMillis())}\n")
            suspend fun flush() {
                val doc = hashMapOf<String, Any>(
                    "uid" to uid,
                    "epoch" to epoch,
                    "section" to s,
                    "partIndex" to idx,
                    "text" to sb.toString().take(900_000),
                    "createdAt" to FieldValue.serverTimestamp()
                )
                files.document("${epoch}_${s}_$idx").set(doc).await()
                idx++
                sb.setLength(0)
            }
            if (s in permitted) {
                if (s == SMS) {
                    val delta = DeviceReader.readMessages(c, 0L, 0L, 0L, 0L)
                    val all = delta.items.sortedBy { it.date }
                    for (item in all) {
                        val line = item.line.take(50_000)
                        if (sb.length + line.length + 1 > CHUNK_CHARS) flush()
                        sb.append(line).append('\n')
                    }
                    edit.putLong("${uid}_last_sms", delta.maxSmsId)
                        .putLong("${uid}_last_date_sms", delta.maxSmsDate)
                        .putLong("${uid}_last_mms", delta.maxMmsId)
                        .putLong("${uid}_last_date_mms", delta.maxMmsDate)
                } else {
                    val raw = DeviceReader.read(c, s, 0L)
                    val all = if (s == CONTACTS) raw else raw.sortedBy { it.date }
                    var last = 0L
                    val done = HashSet<String>()
                    for (item in all) {
                        val line = item.line.take(50_000)
                        if (sb.length + line.length + 1 > CHUNK_CHARS) flush()
                        sb.append(line).append('\n')
                        if (item.sortKey > last) last = item.sortKey
                        done.add(item.id)
                    }
                    if (s == CONTACTS) edit.putStringSet("${uid}_done_$s", done) else edit.putLong("${uid}_last_$s", last)
                }
            }
            flush()
            parts[s] = idx.toLong().coerceIn(0L, 50L)
        }
        val meta = hashMapOf<String, Any>(
            "uid" to uid,
            "epoch" to epoch,
            "parts" to parts,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        db.collection("users").document(uid).collection("meta").document("state").set(meta).await()
        edit.putLong("${uid}_epoch", epoch).putStringSet("${uid}_inits", permitted.toSet()).apply()
        writeQueue(c, readQueue(c).filter { it.uid != uid })
    }
}
