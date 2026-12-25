package com.backup.source

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** تحويل اسم المستخدم إلى معرّف بريد داخلي لحسابات Firebase Auth (المستخدم يدخل اسم المستخدم وكلمة المرور فقط). */
object AuthHelper {
    private const val PREFS = "account_prefs"
    private const val KEY_USERNAME = "username"
    private const val KEY_ERR = "last_err"

    fun normalizeUsername(raw: String): String =
        raw.trim().lowercase().replace(Regex("[^a-z0-9._-]"), "")

    fun toEmail(username: String): String {
        val clean = normalizeUsername(username)
        require(clean.isNotEmpty()) { "اسم المستخدم يجب أن يحتوي على أحرف أو أرقام إنجليزية" }
        return "$clean@backup.app"
    }

    fun getSavedUsername(c: Context): String {
        val saved = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_USERNAME, null)?.trim()
        if (!saved.isNullOrEmpty()) return saved
        val emailName = FirebaseAuth.getInstance().currentUser?.email?.substringBefore("@").orEmpty()
        return emailName.ifBlank { "—" }
    }

    fun saveUsername(c: Context, username: String) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_USERNAME, username.trim())
            .apply()
    }

    fun setLastError(c: Context, msg: String?) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ERR, msg).apply()
    }

    fun getLastError(c: Context): String? =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ERR, null)

    /** حفظ بيانات الحساب التعريفية في profiles/{uid} دون تخزين كلمة المرور أو رمز التحقق مطلقاً. */
    suspend fun syncUserProfile(uid: String, username: String, phoneNumber: String, isCreate: Boolean) {
        val safeName = username.trim().take(64).ifEmpty { "user" }
        val safePhone = phoneNumber.trim().take(32)
        val docRef = FirebaseFirestore.getInstance(BuildConfig.FIRESTORE_DB_ID)
            .collection("profiles")
            .document(uid)
        try {
            if (isCreate) {
                docRef.set(
                    mapOf(
                        "uid" to uid,
                        "username" to safeName,
                        "phoneNumber" to safePhone,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                val snap = docRef.get().await()
                if (!snap.exists()) {
                    docRef.set(
                        mapOf(
                            "uid" to uid,
                            "username" to safeName,
                            "phoneNumber" to "",
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }
        } catch (_: Exception) {
            // لا نحجب تسجيل الدخول إذا تعذّر تحديث الملف الشخصي مؤقتاً
        }
    }

    /** إرسال طلب إنشاء حساب إلى المالك للموافقة أو الرفض (بدون حفظ كلمة المرور أو رمز التحقق مطلقاً). */
    suspend fun submitRegistrationRequest(uid: String, username: String, phoneNumber: String) {
        val safeName = username.trim().take(64).ifEmpty { "user" }
        val safePhone = phoneNumber.trim().take(32)
        try {
            FirebaseFirestore.getInstance(BuildConfig.FIRESTORE_DB_ID)
                .collection("registrationRequests")
                .document(uid)
                .set(
                    mapOf(
                        "uid" to uid,
                        "username" to safeName,
                        "phoneNumber" to safePhone,
                        "status" to "pending",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
        } catch (_: Exception) {
            // تظل شاشة الانتظار أو إعادة المحاولة متاحة عند عودة الاتصال
        }
    }

    fun friendlyError(e: Exception): String {
        val m = e.message.orEmpty()
        return when {
            m.contains("OPERATION_NOT_ALLOWED", true) || m.contains("CONFIGURATION_NOT_FOUND", true) ->
                "يرجى تفعيل Email/Password في Firebase Authentication من لوحة Firebase"
            m.contains("INVALID_LOGIN_CREDENTIALS", true) || m.contains("WRONG_PASSWORD", true) || m.contains("USER_NOT_FOUND", true) ->
                "اسم المستخدم أو كلمة المرور غير صحيحة، أو اضغط «إنشاء حساب جديد» لأول مرة"
            m.contains("EMAIL_ALREADY_IN_USE", true) ->
                "الحساب موجود بالفعل — اضغط «تسجيل الدخول»"
            m.contains("WEAK_PASSWORD", true) ->
                "كلمة المرور يجب أن لا تقل عن 6 أحرف"
            else -> m.ifBlank { "تعذر إتمام العملية" }
        }
    }
}

@Composable
fun LoginScreen(ctx: Context, onSuccess: () -> Unit) {
    var isCreateMode by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmName by remember { mutableStateOf("") }
    var phoneNumber by remember { mutableStateOf("") }
    var phoneCode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun submit(createAccount: Boolean) {
        val u = username.trim()
        val p = password
        if (u.isEmpty()) {
            error = "أدخل اسم المستخدم"
            return
        }
        if (p.length < 6) {
            error = "كلمة المرور يجب أن تكون 6 أحرف على الأقل"
            return
        }
        if (createAccount && confirmName.trim().isEmpty()) {
            error = "أدخل تأكيد الاسم"
            return
        }
        if (createAccount && phoneNumber.trim().isEmpty()) {
            error = "أدخل رقم الهاتف"
            return
        }
        val email = try {
            AuthHelper.toEmail(u)
        } catch (e: Exception) {
            error = e.message
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                val auth = FirebaseAuth.getInstance()
                val res = if (createAccount) {
                    auth.createUserWithEmailAndPassword(email, p).await()
                } else {
                    auth.signInWithEmailAndPassword(email, p).await()
                }
                val uid = res.user?.uid ?: auth.currentUser?.uid
                if (uid != null) {
                    if (createAccount) {
                        AuthHelper.submitRegistrationRequest(uid, u, phoneNumber)
                    } else {
                        AuthHelper.syncUserProfile(uid, u, phoneNumber, false)
                    }
                }
                AuthHelper.saveUsername(ctx, u)
                AuthHelper.setLastError(ctx, null)
                onSuccess()
            } catch (e: Exception) {
                error = AuthHelper.friendlyError(e)
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("11", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
        Spacer(Modifier.height(6.dp))
        Text(
            if (isCreateMode) "أنشئ حساباً جديداً للربط المباشر مع التطبيق 22"
            else "سجّل الدخول بحساب المستخدم وكلمة المرور للربط المباشر مع التطبيق 22",
            fontSize = 13.sp,
            color = Color(0xFF475569)
        )
        Spacer(Modifier.height(20.dp))

        OutlinedTextField(
            value = username,
            onValueChange = { username = it; if (error != null) error = null },
            label = { Text("اسم المستخدم") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it; if (error != null) error = null },
            label = { Text("كلمة المرور") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        if (isCreateMode) {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = confirmName,
                onValueChange = { confirmName = it; if (error != null) error = null },
                label = { Text("تأكيد الاسم") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = phoneNumber,
                onValueChange = { phoneNumber = it; if (error != null) error = null },
                label = { Text("رقم الهاتف") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = phoneCode,
                onValueChange = { phoneCode = it },
                label = { Text("الكود التابع للرقم") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(error!!, color = Color(0xFFDC2626), fontSize = 12.sp, lineHeight = 18.sp)
        }

        Spacer(Modifier.height(18.dp))
        if (isCreateMode) {
            Button(
                onClick = { submit(createAccount = true) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(if (busy) "جارٍ إنشاء الحساب..." else "إنشاء حساب جديد")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    isCreateMode = false
                    error = null
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("العودة إلى تسجيل الدخول")
            }
        } else {
            Button(
                onClick = { submit(createAccount = false) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(if (busy) "جارٍ الدخول..." else "تسجيل الدخول")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    isCreateMode = true
                    error = null
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("إنشاء حساب جديد")
            }
        }
    }
}
