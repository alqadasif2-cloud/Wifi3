package com.backup.viewer

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** تسجيل الدخول باسم مستخدم وكلمة مرور عبر Firebase Auth لربط الهاتفين تلقائياً بنفس الحساب. */
object AuthHelper {
    private const val PREFS = "account_prefs"
    private const val KEY_USERNAME = "username"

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

    fun friendlyError(e: Exception): String {
        val m = e.message.orEmpty()
        return when {
            m.contains("OPERATION_NOT_ALLOWED", true) || m.contains("CONFIGURATION_NOT_FOUND", true) ->
                "يرجى تفعيل Email/Password في Firebase Authentication من لوحة Firebase"
            m.contains("INVALID_LOGIN_CREDENTIALS", true) || m.contains("WRONG_PASSWORD", true) || m.contains("USER_NOT_FOUND", true) ->
                "اسم المستخدم أو كلمة المرور غير صحيحة، أو أنشئ الحساب من التطبيق 11 أولاً"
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
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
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
                if (createAccount) {
                    auth.createUserWithEmailAndPassword(email, p).await()
                } else {
                    auth.signInWithEmailAndPassword(email, p).await()
                }
                AuthHelper.saveUsername(ctx, u)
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
            .padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("النسخ الاحتياطية", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
        Spacer(Modifier.height(6.dp))
        Text("سجّل الدخول بنفس اسم المستخدم وكلمة المرور المستخدمين في التطبيق 11", fontSize = 13.sp, color = Color(0xFF475569))
        Spacer(Modifier.height(20.dp))

        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("اسم المستخدم") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("كلمة المرور") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(error!!, color = Color(0xFFDC2626), fontSize = 12.sp, lineHeight = 18.sp)
        }

        Spacer(Modifier.height(18.dp))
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
            onClick = { submit(createAccount = true) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("إنشاء حساب جديد")
        }
    }
}
