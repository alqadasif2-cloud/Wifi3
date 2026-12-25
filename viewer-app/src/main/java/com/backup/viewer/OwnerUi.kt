package com.backup.viewer

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatCreatedAt(ms: Long): String {
    if (ms <= 0L) return "غير محدد"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))
}

@Composable
fun OwnerDashboard(ownerName: String, onLogout: () -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var directUsername by remember { mutableStateOf("") }
    var directBusy by remember { mutableStateOf(false) }
    var directError by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<UserProfile?>(null) }
    var deletingUid by remember { mutableStateOf<String?>(null) }

    val q = query.trim()
    val filtered = remember(Engine.users, q) {
        if (q.isEmpty()) Engine.users
        else Engine.users.filter {
            it.username.contains(q, ignoreCase = true) ||
                it.phoneNumber.contains(q, ignoreCase = true) ||
                it.uid.contains(q, ignoreCase = true)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.primary, shadowElevation = 4.dp) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "لوحة المالك • $ownerName",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                        Text(
                            "عدد المستخدمين: ${Engine.users.size}",
                            color = Color(0xCCFFFFFF),
                            fontSize = 12.sp
                        )
                    }
                    TextButton(onClick = { Engine.startUsersListener() }) {
                        Text("تحديث", color = Color.White)
                    }
                    TextButton(onClick = onLogout) {
                        Text("خروج", color = Color.White)
                    }
                }
            }
        }
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            // Direct Owner Login Into Any User Account
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                shape = RoundedCornerShape(14.dp),
                color = Color.White,
                shadowElevation = 1.dp
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        "دخول مباشر إلى أي حساب مستخدم",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = Color(0xFF0F172A)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "اكتب اسم المستخدم أو المعرّف (UID) للدخول إلى حسابه دون كلمة مرور.",
                        fontSize = 11.sp,
                        color = Color(0xFF64748B)
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = directUsername,
                            onValueChange = {
                                directUsername = it
                                if (directError != null) directError = null
                            },
                            singleLine = true,
                            placeholder = { Text("اسم المستخدم أو UID", fontSize = 13.sp) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                directBusy = true
                                directError = null
                                Engine.openUserByUsername(ctx, directUsername) { ok, err ->
                                    directBusy = false
                                    if (!ok) {
                                        directError = err ?: "تعذر الدخول إلى الحساب"
                                    } else {
                                        directUsername = ""
                                    }
                                }
                            },
                            enabled = !directBusy,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(if (directBusy) "..." else "دخول", fontSize = 13.sp)
                        }
                    }
                    if (!directError.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(directError!!, fontSize = 11.sp, color = Color(0xFFDC2626))
                    }
                }
            }

            val pendingRequests = remember(Engine.requests) {
                Engine.requests.filter { it.status == "pending" }
            }
            if (pendingRequests.isNotEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFFFFBEB)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "طلبات حسابات بانتظار موافقتك (${pendingRequests.size})",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = Color(0xFF92400E)
                        )
                        pendingRequests.forEach { req ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color.White,
                                shadowElevation = 1.dp
                            ) {
                                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                    Text(req.username, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(
                                        "الهاتف: ${req.phoneNumber.ifBlank { "غير مسجل" }}",
                                        fontSize = 12.sp,
                                        color = Color(0xFF475569)
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                Engine.decideRequest(req, true) { ok, err ->
                                                    Toast.makeText(
                                                        ctx,
                                                        if (ok) "تمت الموافقة على حساب ${req.username}" else (err ?: "تعذر التنفيذ"),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669))
                                        ) { Text("موافقة", fontSize = 12.sp) }
                                        OutlinedButton(
                                            onClick = {
                                                Engine.decideRequest(req, false) { ok, err ->
                                                    Toast.makeText(
                                                        ctx,
                                                        if (ok) "تم رفض طلب ${req.username}" else (err ?: "تعذر التنفيذ"),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFDC2626))
                                        ) { Text("رفض", fontSize = 12.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("تصفية القائمة بالاسم أو رقم الهاتف") },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFFEFF6FF)
            ) {
                Text(
                    "لأسباب أمنية لا يتم تخزين أو عرض كلمات المرور كنص مكشوف. الدخول المباشر يبقيك مسجّلاً بحساب المالك مع عرض كامل بيانات المستخدم المختار.",
                    modifier = Modifier.padding(10.dp),
                    fontSize = 11.sp,
                    color = Color(0xFF1E3A8A),
                    lineHeight = 16.sp
                )
            }

            if (!Engine.usersError.isNullOrBlank()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFFEF2F2)
                ) {
                    Text(
                        Engine.usersError!!,
                        modifier = Modifier.padding(12.dp),
                        fontSize = 12.sp,
                        color = Color(0xFFB91C1C),
                        lineHeight = 18.sp
                    )
                }
            }

            if (Engine.usersLoading && Engine.users.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (filtered.isEmpty()) {
                EmptyBox("لا يوجد مستخدمون مسجلون حالياً")
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.uid }) { user ->
                        UserDirectoryCard(
                            user = user,
                            deleting = deletingUid == user.uid,
                            onView = { Engine.selectUser(ctx, user) },
                            onDeleteClick = { pendingDelete = user }
                        )
                    }
                }
            }
        }
    }

    val target = pendingDelete
    if (target != null) {
        AlertDialog(
            onDismissRequest = { if (deletingUid == null) pendingDelete = null },
            title = { Text("حذف المستخدم") },
            text = {
                Text(
                    "سيتم حذف ملف المستخدم «${target.username}» وجميع بيانات النسخ الاحتياطية الخاصة به (المكالمات، الرسائل، جهات الاتصال) من Firestore. لا يمكن التراجع عن ذلك.",
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        deletingUid = target.uid
                        pendingDelete = null
                        Engine.deleteUser(ctx, target.uid) { ok, err ->
                            deletingUid = null
                            Toast.makeText(
                                ctx,
                                if (ok) "تم حذف المستخدم وبياناته" else (err ?: "تعذر الحذف"),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                ) {
                    Text("حذف نهائي")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("إلغاء")
                }
            }
        )
    }
}

@Composable
private fun UserDirectoryCard(
    user: UserProfile,
    deleting: Boolean,
    onView: () -> Unit,
    onDeleteClick: () -> Unit
) {
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(user.username.take(1).uppercase().ifEmpty { "U" }, Color(0xFF2563EB))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    user.username,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "الهاتف: ${user.phoneNumber.ifBlank { "غير مسجل" }}",
                    fontSize = 13.sp,
                    color = Color(0xFF334155)
                )
                Text(
                    "التسجيل: ${formatCreatedAt(user.createdAtMs)}",
                    fontSize = 11.sp,
                    color = Color.Gray
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .background(Color(0xFFF8FAFC), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                "كلمة المرور: محمية ومشفرة (غير قابلة للعرض)",
                fontSize = 11.sp,
                color = Color(0xFF475569)
            )
            Text(
                "المعرّف: ${user.uid}",
                fontSize = 11.sp,
                color = Color(0xFF64748B),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onView,
                enabled = !deleting,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("دخول مباشر للحساب", fontSize = 13.sp)
            }
            OutlinedButton(
                onClick = onDeleteClick,
                enabled = !deleting,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFDC2626))
            ) {
                Text(if (deleting) "جارٍ الحذف..." else "حذف", fontSize = 13.sp)
            }
        }
    }
}
