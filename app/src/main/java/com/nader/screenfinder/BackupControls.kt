package com.nader.screenfinder

import android.os.Build
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import com.nader.screenfinder.data.LocalBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun InstallerStatus() {
    val c=LocalContext.current
    var status by remember { mutableStateOf("בודק קובצי התקנה…") }
    var expanded by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf("") }
    var files by remember { mutableStateOf("") }
    val dir=remember { File(c.cacheDir,"updates") }
    LaunchedEffect(Unit) {
        while (true) {
            val prefs=c.getSharedPreferences("installers",android.content.Context.MODE_PRIVATE)
            report=listOfNotNull(prefs.getString("download",null)?.let { "מיקום ההורדה האחרונה\n$it" },
                prefs.getString("report",null)).joinToString("\n")
            val list=withContext(Dispatchers.IO) {
                if (!dir.exists()) emptyList() else dir.listFiles()?.filter { it.isFile && it.extension=="apk" }
                    ?.map { it.name to it.length() }
            }
            status=if (list==null) "לא ניתן לקרוא את תיקיית העדכונים"
                else "קובצי התקנה במטמון · ${list.size} · ${Formatter.formatFileSize(c,list.sumOf { it.second })}"
            files=list.orEmpty().joinToString("\n") { it.first+" · "+Formatter.formatFileSize(c,it.second) }
            delay(3000)
        }
    }
    TextButton(onClick={ expanded=!expanded }) { Text(if (expanded) "הסתר פירוט עדכונים" else "איפה נשמרו העדכונים?") }
    Text(status,fontSize=13.sp)
    if (expanded) {
        Text("תיקיית עדכונים פרטית",fontSize=13.sp)
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(dir.absolutePath+"\n"+report,fontSize=12.sp)
        }
        if (files.isNotEmpty()) Text(files,fontSize=12.sp)
        Text("קובצי התקנה של גרסאות שכבר הותקנו נמחקים בפתיחה הבאה. תוצאות הסריקה נשמרות בנפרד.",fontSize=12.sp)
    }
}

@androidx.annotation.RequiresApi(29)
@Composable
internal fun LocalCopyControls() {
    val c=LocalContext.current.applicationContext
    val p=remember { LocalBackup.prefs(c) }
    val scope=rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(p.getBoolean("automatic",false)) }
    var note by remember { mutableStateOf("") }
    fun refresh() {
        note=listOfNotNull(p.getString("latest",null)?.let { "גיבוי אחרון שאומת\n$it" },
            p.getString("error",null)).joinToString("\n")
    }
    LaunchedEffect(Unit) { while(true) { refresh();delay(3000) } }
    fun runCopy(auto:Boolean) {
        busy=true
        scope.launch {
            try { LocalBackup.save(c,auto);refresh() }
            finally { busy=false }
        }
    }
    Text("Download/Screenote",fontSize=14.sp)
    Text("גיבוי אוטומטי מתוכנן כל 12 שעות. נשמרים שני גיבויים אוטומטיים אחרונים. עותקים ידניים נשארים עד שתמחק אותם.",fontSize=12.sp)
    Row {
        Button(enabled=!busy,onClick={runCopy(false)}) { Text("גבה עכשיו") }
        TextButton(enabled=!busy,onClick={
            enabled=!enabled
            LocalBackup.enable(c,enabled)
            if (enabled) runCopy(true)
        }) { Text(if (enabled) "כבה גיבוי אוטומטי" else "הפעל גיבוי אוטומטי") }
    }
    if (busy) Text("שומר ומאמת… השאר את החלון פתוח")
    if (note.isNotEmpty()) Text(note,fontSize=13.sp,color=MaterialTheme.colorScheme.primary)
}
