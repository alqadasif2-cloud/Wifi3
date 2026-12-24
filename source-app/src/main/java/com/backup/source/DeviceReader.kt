package com.backup.source

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val SMS = "sms"
const val CALLS = "calls"
const val CONTACTS = "contacts"
val SECTIONS = listOf(SMS, CALLS, CONTACTS)

/** line = السطر كما سيُكتب في ملف TXT:  التاريخ | النوع | الرقم | ... */
class Item(val id: String, val sortKey: Long, val date: Long, val line: String)

data class MessagesDelta(
    val items: List<Item>,
    val maxSmsId: Long,
    val maxSmsDate: Long,
    val maxMmsId: Long,
    val maxMmsDate: Long
)

object DeviceReader {
    fun stamp(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
    private fun clean(x: String) = x.replace("\r", " ").replace("\n", " ").replace(" | ", " / ").trim()

    fun hasPerm(c: Context, s: String): Boolean {
        val p = when (s) {
            SMS -> Manifest.permission.READ_SMS
            CALLS -> Manifest.permission.READ_CALL_LOG
            else -> Manifest.permission.READ_CONTACTS
        }
        return ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED
    }

    /** after: لا يقرأ إلا السجلات ذات المعرّف الأكبر (للرسائل والمكالمات). */
    fun read(c: Context, s: String, after: Long): List<Item> = try {
        when (s) {
            SMS -> readMessages(c, after, Long.MAX_VALUE, 0L, Long.MAX_VALUE).items
            CALLS -> calls(c, after)
            else -> contacts(c)
        }
    } catch (e: SecurityException) { emptyList() }

    fun readMessages(
        c: Context,
        afterSmsId: Long,
        afterSmsDate: Long,
        afterMmsId: Long,
        afterMmsDate: Long
    ): MessagesDelta {
        if (!hasPerm(c, SMS)) {
            return MessagesDelta(emptyList(), afterSmsId, afterSmsDate, afterMmsId, afterMmsDate)
        }
        val out = ArrayList<Item>()
        val contactCache = HashMap<String, String>()
        val threadCache = HashMap<Long, String>()
        val fallbackMap = lazy { buildFallbackContactsMap(c) }
        val canonicalMap = lazy { loadCanonicalAddresses(c) }
        val convRecipientMap = lazy { loadConversationRecipients(c) }

        var maxSmsId = afterSmsId
        var maxSmsDate = afterSmsDate
        var maxMmsId = afterMmsId
        var maxMmsDate = afterMmsDate

        try {
            val smsSel = if (afterSmsDate == Long.MAX_VALUE) {
                "_id > ? AND type IN (1, 2, 5)"
            } else {
                "(_id > ? OR date > ?) AND type IN (1, 2, 5)"
            }
            val smsArgs = if (afterSmsDate == Long.MAX_VALUE) {
                arrayOf(afterSmsId.toString())
            } else {
                arrayOf(afterSmsId.toString(), afterSmsDate.toString())
            }

            c.contentResolver.query(
                Uri.parse("content://sms"),
                arrayOf("_id", "address", "body", "date", "type", "thread_id"),
                smsSel,
                smsArgs,
                "_id ASC"
            )?.use { q ->
                while (q.moveToNext()) {
                    val id = q.getLong(0)
                    var addr = clean(q.getString(1) ?: "")
                    val body = clean(q.getString(2) ?: "")
                    val date = q.getLong(3)
                    val kind = if (q.getInt(4) == 1) "واردة" else "مرسلة"
                    val threadId = q.getLong(5)
                    if (addr.isEmpty() && threadId > 0L) {
                        addr = resolveThreadAddress(c, threadId, threadCache, canonicalMap, convRecipientMap)
                    }
                    val contactName = lookupContactName(c, addr, contactCache, fallbackMap)
                    out.add(Item(id.toString(), id, date, "${stamp(date)} | $kind | $addr | $contactName | $body"))
                    if (id > maxSmsId) maxSmsId = id
                    if (date > maxSmsDate) maxSmsDate = date
                }
            }
        } catch (_: Exception) {
        }

        try {
            val afterMmsDateSec = if (afterMmsDate == Long.MAX_VALUE) Long.MAX_VALUE else afterMmsDate / 1000L
            val mmsSel = if (afterMmsDateSec == Long.MAX_VALUE) {
                "_id > ? AND msg_box IN (1, 2, 5)"
            } else {
                "(_id > ? OR date > ?) AND msg_box IN (1, 2, 5)"
            }
            val mmsArgs = if (afterMmsDateSec == Long.MAX_VALUE) {
                arrayOf(afterMmsId.toString())
            } else {
                arrayOf(afterMmsId.toString(), afterMmsDateSec.toString())
            }

            c.contentResolver.query(
                Uri.parse("content://mms"),
                arrayOf("_id", "date", "msg_box", "thread_id"),
                mmsSel,
                mmsArgs,
                "_id ASC"
            )?.use { q ->
                while (q.moveToNext()) {
                    val mmsId = q.getLong(0)
                    val rawDate = q.getLong(1)
                    val dateMs = if (rawDate in 1L..9_999_999_999L) rawDate * 1000L else rawDate
                    val msgBox = q.getInt(2)
                    val threadId = q.getLong(3)
                    val kind = if (msgBox == 1) "واردة" else "مرسلة"

                    var addr = readMmsAddress(c, mmsId, msgBox)
                    if (addr.isEmpty() && threadId > 0L) {
                        addr = resolveThreadAddress(c, threadId, threadCache, canonicalMap, convRecipientMap)
                    }
                    val body = readMmsBody(c, mmsId)
                    if (body.isEmpty() && addr.isEmpty()) continue

                    val contactName = lookupContactName(c, addr, contactCache, fallbackMap)
                    out.add(Item("mms_$mmsId", mmsId, dateMs, "${stamp(dateMs)} | $kind | $addr | $contactName | $body"))
                    if (mmsId > maxMmsId) maxMmsId = mmsId
                    if (dateMs > maxMmsDate) maxMmsDate = dateMs
                }
            }
        } catch (_: Exception) {
        }

        return MessagesDelta(out, maxSmsId, maxSmsDate, maxMmsId, maxMmsDate)
    }

    private fun normalizeDigits(raw: String): String = raw.filter { it.isDigit() }

    private fun buildFallbackContactsMap(c: Context): Map<String, String> {
        val map = HashMap<String, String>()
        if (!hasPerm(c, CONTACTS)) return map
        try {
            val cols = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            c.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, cols, null, null, null)?.use { q ->
                while (q.moveToNext()) {
                    val name = clean(q.getString(0) ?: "")
                    val num = clean(q.getString(1) ?: "")
                    if (name.isEmpty() || num.isEmpty()) continue
                    map.putIfAbsent(num.lowercase(Locale.US), name)
                    val digits = normalizeDigits(num)
                    if (digits.isNotEmpty()) {
                        map.putIfAbsent(digits, name)
                        if (digits.length >= 9) map.putIfAbsent(digits.takeLast(9), name)
                        if (digits.length >= 8) map.putIfAbsent(digits.takeLast(8), name)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun lookupContactName(
        c: Context,
        number: String,
        cache: MutableMap<String, String>,
        fallbackMap: Lazy<Map<String, String>>
    ): String {
        val raw = number.trim()
        if (raw.isEmpty()) return ""
        cache[raw]?.let { return it }

        var resolved = ""
        if (hasPerm(c, CONTACTS)) {
            try {
                val uri = Uri.withAppendedPath(
                    ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(raw)
                )
                c.contentResolver.query(
                    uri,
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { q ->
                    if (q.moveToFirst()) {
                        resolved = clean(q.getString(0) ?: "")
                    }
                }
            } catch (_: Exception) {
                resolved = ""
            }

            if (resolved.isEmpty()) {
                val map = fallbackMap.value
                resolved = map[raw.lowercase(Locale.US)] ?: ""
                if (resolved.isEmpty()) {
                    val digits = normalizeDigits(raw)
                    if (digits.isNotEmpty()) {
                        resolved = map[digits]
                            ?: (if (digits.length >= 9) map[digits.takeLast(9)] else null)
                            ?: (if (digits.length >= 8) map[digits.takeLast(8)] else null)
                            ?: ""
                    }
                }
            }
        }

        cache[raw] = resolved
        return resolved
    }

    private fun loadCanonicalAddresses(c: Context): Map<String, String> {
        val map = HashMap<String, String>()
        try {
            c.contentResolver.query(
                Uri.parse("content://mms-sms/canonical-addresses"),
                null,
                null,
                null,
                null
            )?.use { q ->
                val idIdx = q.getColumnIndex("_id")
                val addrIdx = q.getColumnIndex("address")
                if (idIdx >= 0 && addrIdx >= 0) {
                    while (q.moveToNext()) {
                        val id = q.getString(idIdx)?.trim() ?: continue
                        val addr = clean(q.getString(addrIdx) ?: "")
                        if (addr.isNotEmpty() && addr != "insert-address-token") {
                            map[id] = addr
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun loadConversationRecipients(c: Context): Map<Long, List<String>> {
        val map = HashMap<Long, List<String>>()
        try {
            c.contentResolver.query(
                Uri.parse("content://mms-sms/conversations?simple=true"),
                null,
                null,
                null,
                null
            )?.use { q ->
                val idIdx = q.getColumnIndex("_id")
                val recIdx = q.getColumnIndex("recipient_ids")
                if (idIdx >= 0 && recIdx >= 0) {
                    while (q.moveToNext()) {
                        val tid = q.getLong(idIdx)
                        val recIds = (q.getString(recIdx) ?: "").trim().split(" ").filter { it.isNotBlank() }
                        if (tid > 0L && recIds.isNotEmpty()) {
                            map[tid] = recIds
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun readMmsAddress(c: Context, mmsId: Long, msgBox: Int): String {
        var fallback = ""
        val preferredType = if (msgBox == 1) 137 else 151
        try {
            c.contentResolver.query(
                Uri.parse("content://mms/$mmsId/addr"),
                arrayOf("address", "type"),
                null,
                null,
                null
            )?.use { q ->
                while (q.moveToNext()) {
                    val addr = clean(q.getString(0) ?: "")
                    val type = q.getInt(1)
                    if (addr.isEmpty() || addr.equals("insert-address-token", ignoreCase = true)) continue
                    if (type == preferredType) return addr
                    if (fallback.isEmpty()) fallback = addr
                }
            }
        } catch (_: Exception) {
        }
        return fallback
    }

    private fun readMmsBody(c: Context, mmsId: Long): String {
        val textParts = ArrayList<String>()
        var hasMedia = false
        try {
            c.contentResolver.query(
                Uri.parse("content://mms/part"),
                arrayOf("_id", "ct", "text", "_data"),
                "mid = ?",
                arrayOf(mmsId.toString()),
                null
            )?.use { q ->
                while (q.moveToNext()) {
                    val partId = q.getLong(0)
                    val ct = (q.getString(1) ?: "").lowercase(Locale.US)
                    if (ct == "application/smil") continue
                    if (ct == "text/plain") {
                        var text = q.getString(2)
                        if (text.isNullOrBlank() && !q.getString(3).isNullOrBlank()) {
                            try {
                                c.contentResolver.openInputStream(Uri.parse("content://mms/part/$partId"))?.use { ins ->
                                    text = ins.bufferedReader(Charsets.UTF_8).readText()
                                }
                            } catch (_: Exception) {
                            }
                        }
                        val cleaned = clean(text ?: "")
                        if (cleaned.isNotEmpty()) textParts.add(cleaned)
                    } else if (ct.startsWith("image/") || ct.startsWith("video/") || ct.startsWith("audio/")) {
                        hasMedia = true
                    }
                }
            }
        } catch (_: Exception) {
        }
        if (textParts.isNotEmpty()) return clean(textParts.joinToString(" "))
        return if (hasMedia) "[رسالة وسائط]" else ""
    }

    private fun resolveThreadAddress(
        c: Context,
        threadId: Long,
        threadCache: MutableMap<Long, String>,
        canonicalMap: Lazy<Map<String, String>>,
        convRecipientMap: Lazy<Map<Long, List<String>>>
    ): String {
        if (threadId <= 0L) return ""
        threadCache[threadId]?.let { return it }
        var addr = ""

        // 1) Look up another SMS in the same thread_id that already has an address
        try {
            c.contentResolver.query(
                Uri.parse("content://sms"),
                arrayOf("address"),
                "thread_id = ? AND address IS NOT NULL AND address != ''",
                arrayOf(threadId.toString()),
                "_id DESC"
            )?.use { q ->
                while (q.moveToNext()) {
                    val candidate = clean(q.getString(0) ?: "")
                    if (candidate.isNotEmpty()) {
                        addr = candidate
                        break
                    }
                }
            }
        } catch (_: Exception) {
        }

        // 2) Look up canonical address via conversations?simple=true (no selection/projection restrictions)
        if (addr.isEmpty()) {
            val recIds = convRecipientMap.value[threadId].orEmpty()
            if (recIds.isNotEmpty()) {
                val cMap = canonicalMap.value
                val resolvedList = recIds.mapNotNull { cMap[it]?.takeIf { a -> a.isNotBlank() } }
                if (resolvedList.isNotEmpty()) {
                    addr = clean(resolvedList.joinToString("، "))
                }
            }
        }

        // 3) Fallback to MMS in the same thread_id
        if (addr.isEmpty()) {
            try {
                c.contentResolver.query(
                    Uri.parse("content://mms"),
                    arrayOf("_id", "msg_box"),
                    "thread_id = ?",
                    arrayOf(threadId.toString()),
                    "_id DESC"
                )?.use { q ->
                    while (q.moveToNext()) {
                        val mid = q.getLong(0)
                        val box = q.getInt(1)
                        val candidate = readMmsAddress(c, mid, box)
                        if (candidate.isNotEmpty()) {
                            addr = candidate
                            break
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        threadCache[threadId] = addr
        return addr
    }

    private fun timeOnly(ms: Long): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ms))

    private fun formatDuration(sec: Long): String {
        if (sec <= 0L) return "0 ثانية"
        val h = sec / 3600L
        val m = (sec % 3600L) / 60L
        val s = sec % 60L
        return buildString {
            if (h > 0L) append("${h} س ")
            if (m > 0L) append("${m} د ")
            if (s > 0L || (h == 0L && m == 0L)) append("${s} ث")
        }.trim()
    }

    private fun numberTypeLabel(type: Int, label: String): String = when (type) {
        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE -> "جوال"
        ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> "منزل"
        ContactsContract.CommonDataKinds.Phone.TYPE_WORK -> "عمل"
        ContactsContract.CommonDataKinds.Phone.TYPE_MAIN -> "رئيسي"
        ContactsContract.CommonDataKinds.Phone.TYPE_CUSTOM -> label.ifBlank { "مخصص" }
        else -> ""
    }

    private fun calls(c: Context, after: Long): List<Item> {
        val out = ArrayList<Item>()
        val contactCache = HashMap<String, String>()
        val fallbackMap = lazy { buildFallbackContactsMap(c) }
        val cols = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls.TYPE,
            CallLog.Calls.CACHED_NUMBER_TYPE,
            CallLog.Calls.CACHED_NUMBER_LABEL,
            CallLog.Calls.GEOCODED_LOCATION,
            CallLog.Calls.COUNTRY_ISO,
            CallLog.Calls.FEATURES,
            CallLog.Calls.NUMBER_PRESENTATION
        )
        c.contentResolver.query(CallLog.Calls.CONTENT_URI, cols, "${CallLog.Calls._ID} > ?", arrayOf(after.toString()),
            "${CallLog.Calls._ID} ASC")?.use { q ->
            while (q.moveToNext()) {
                val id = q.getLong(0)
                val num = clean(q.getString(1) ?: "")
                var name = clean(q.getString(2) ?: "")
                if (name.isEmpty() && num.isNotEmpty()) {
                    name = lookupContactName(c, num, contactCache, fallbackMap)
                }
                val date = q.getLong(3)
                val dur = q.getLong(4).coerceAtLeast(0L)
                val kind = when (q.getInt(5)) { 1 -> "واردة"; 2 -> "صادرة"; 3 -> "فائتة"; 5 -> "مرفوضة"; else -> "أخرى" }
                val numType = numberTypeLabel(q.getInt(6), clean(q.getString(7) ?: ""))
                val geo = clean(q.getString(8) ?: "")
                val iso = clean(q.getString(9) ?: "").uppercase(Locale.US)
                val features = q.getInt(10)
                val pres = q.getInt(11)

                val detailsList = ArrayList<String>()
                detailsList.add("مدة المكالمة: ${formatDuration(dur)}")
                if (dur > 0L) {
                    detailsList.add("الانتهاء: ${timeOnly(date + dur * 1000L)}")
                } else if (kind == "فائتة") {
                    detailsList.add("لم يتم الرد")
                } else if (kind == "مرفوضة") {
                    detailsList.add("تم رفض المكالمة")
                }
                if (numType.isNotEmpty()) detailsList.add("نوع الرقم: $numType")
                when (pres) {
                    CallLog.Calls.PRESENTATION_RESTRICTED -> detailsList.add("رقم خاص / محجوب")
                    CallLog.Calls.PRESENTATION_UNKNOWN -> detailsList.add("رقم غير معروف")
                    CallLog.Calls.PRESENTATION_PAYPHONE -> detailsList.add("هاتف عام")
                }
                if ((features and CallLog.Calls.FEATURES_VIDEO) != 0) detailsList.add("مكالمة فيديو")
                if ((features and CallLog.Calls.FEATURES_HD_CALL) != 0) detailsList.add("صوت HD")
                if ((features and CallLog.Calls.FEATURES_WIFI) != 0) detailsList.add("مكالمة Wi-Fi")
                if (geo.isNotEmpty()) detailsList.add("الموقع: $geo")
                if (iso.isNotEmpty()) detailsList.add("الدولة: $iso")

                val details = clean(detailsList.joinToString(" • "))
                out.add(Item(id.toString(), id, date, "${stamp(date)} | $kind | $num | $name | ${dur}ث | $details"))
            }
        }
        return out
    }

    private fun contacts(c: Context): List<Item> {
        val out = ArrayList<Item>()
        val k = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val cols = arrayOf(ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        c.contentResolver.query(k, cols, null, null, "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC")?.use { q ->
            while (q.moveToNext()) {
                val cid = q.getLong(0)
                val name = clean(q.getString(1) ?: "")
                val num = clean(q.getString(2) ?: "")
                val id = "${cid}_" + num.filter { it.isDigit() }
                out.add(Item(id, 0L, 0L, "$name | $num"))
            }
        }
        return out
    }
}
