package com.backup.viewer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth

val Scheme = lightColorScheme(
    primary = Color(0xFF2563EB), onPrimary = Color.White,
    background = Color(0xFFF3F5F9), surface = Color.White,
    secondaryContainer = Color(0xFFDBE7FF)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = Scheme) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { App() }
                }
            }
        }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    var user by remember { mutableStateOf(FirebaseAuth.getInstance().currentUser) }

    LaunchedEffect(user?.uid) {
        if (user != null) {
            Engine.checkRoleAndStart(ctx)
        } else {
            Engine.stop()
        }
    }

    val doLogout: () -> Unit = {
        Engine.stop()
        Engine.wipe(ctx)
        FirebaseAuth.getInstance().signOut()
        user = null
    }

    if (user == null) {
        LoginScreen(ctx) {
            user = FirebaseAuth.getInstance().currentUser
        }
    } else if (Engine.roleChecking) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text("جارٍ التحقق من صلاحيات الحساب...", color = Color(0xFF475569), fontSize = 13.sp)
            }
        }
    } else if (Engine.isAdmin && Engine.selectedUser == null) {
        OwnerDashboard(
            ownerName = AuthHelper.getSavedUsername(ctx),
            onLogout = doLogout
        )
    } else {
        val selected = Engine.selectedUser
        Viewer(
            titleLabel = selected?.username ?: AuthHelper.getSavedUsername(ctx),
            subtitlePhone = selected?.phoneNumber.orEmpty(),
            onBack = if (Engine.isAdmin && selected != null) {
                { Engine.backToUsersList(ctx) }
            } else null,
            onLogout = doLogout
        )
    }
}

class TabDef(val key: String, val title: String, val icon: String)
val TABS = listOf(
    TabDef(CALLS, "السجلات", "📞"),
    TabDef(SMS, "الرسائل", "✉️"),
    TabDef(CONTACTS, "جهات الاتصال", "👤")
)

@Composable
fun Viewer(
    titleLabel: String,
    subtitlePhone: String = "",
    onBack: (() -> Unit)? = null,
    onLogout: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { Header(titleLabel, subtitlePhone, onLogout) },
        bottomBar = {
            NavigationBar {
                TABS.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i },
                        icon = { Text(t.icon, fontSize = 20.sp) },
                        label = { Text(t.title, fontSize = 12.sp) }
                    )
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (onBack != null) {
                Surface(color = Color(0xFFFEF3C7), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "وضع المالك • دخول مباشر إلى حساب: $titleLabel",
                            modifier = Modifier.weight(1f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF92400E)
                        )
                        TextButton(onClick = onBack) {
                            Text("رجوع للمالك", fontSize = 12.sp, color = Color(0xFF92400E), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { Section(TABS[tab].key, TABS[tab].title) }
        }
    }
}

@Composable
fun Header(
    username: String,
    subtitlePhone: String,
    onLogout: () -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.primary, shadowElevation = 4.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "النسخ الاحتياطية • $username",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
                )
                val info = if (subtitlePhone.isNotBlank()) "$subtitlePhone • ${Engine.status}" else Engine.status
                Text(info, color = Color(0xCCFFFFFF), fontSize = 12.sp)
            }
            TextButton(onClick = onLogout) { Text("خروج", color = Color.White) }
        }
    }
}
