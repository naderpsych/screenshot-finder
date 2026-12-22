package com.nader.screenfinder

import android.content.Context
import android.os.Build
import android.provider.MediaStore.Images.Media
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import com.nader.screenfinder.data.Db
import com.nader.screenfinder.scan.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class Zoom(val scale:Float=1f, val offset:Offset=Offset.Zero) {
    fun move(factor:Float, focus:Offset, pan:Offset, frame:IntSize, aspect:Float):Zoom {
        val next = (scale*factor).coerceIn(1f,8f)
        if (next<=1.001f || frame.width<=0 || frame.height<=0) return Zoom()
        val w=frame.width.toFloat()
        val h=frame.height.toFloat()
        val ratio=if (aspect>0) aspect else w/h
        val dx=((minOf(w,h*ratio)*next-w)/2).coerceAtLeast(0f)
        val dy=((minOf(h,w/ratio)*next-h)/2).coerceAtLeast(0f)
        val anchor=focus-Offset(w/2,h/2)
        val shift=anchor+(offset-anchor)*(next/scale)+pan
        return Zoom(next,Offset(shift.x.coerceIn(-dx,dx),shift.y.coerceIn(-dy,dy)))
    }
}

@Composable
internal fun PhotoViewer(id:Long, zoom:Zoom, change:(Zoom)->Unit, info:()->Unit, modifier:Modifier) {
    val context=LocalContext.current
    var frame by remember(id) { mutableStateOf(IntSize.Zero) }
    var aspect by remember(id) { mutableStateOf(0f) }
    val current by rememberUpdatedState(zoom)
    val update by rememberUpdatedState(change)
    val request=remember(id) {
        ImageRequest.Builder(context).data(Scanner.uri(id)).size(4096,4096).scale(Scale.FIT).build()
    }
    fun toggle(point:Offset) {
        update(if (current.scale>1f) Zoom() else current.move(2.5f,point,Offset.Zero,frame,aspect))
    }
    Box(modifier.clipToBounds().onSizeChanged { frame=it }) {
        Box(Modifier.fillMaxSize().pointerInput(id) {
            detectTapGestures(onDoubleTap = { toggle(it) })
        }.pointerInput(id) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                var pinching=false
                var travel=Offset.Zero
                do {
                    val event=awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed }>=2) pinching=true
                    if (pinching || current.scale>1f) {
                        val center=event.calculateCentroid(useCurrent=false)
                        if (event.changes.any { it.pressed && it.previousPressed }) {
                            val pan=event.calculatePan()
                            val factor=event.calculateZoom()
                            travel+=pan
                            if ((pinching || travel.getDistance()>viewConfiguration.touchSlop) && (pan!=Offset.Zero || factor!=1f))
                                update(current.move(factor,center,pan,frame,aspect))
                        }
                        if (pinching || travel.getDistance()>viewConfiguration.touchSlop && event.changes.any { it.position!=it.previousPosition &&
                                (it.position-it.previousPosition).getDistance()>0.5f })
                            event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        }) {
            AsyncImage(model=request,contentDescription="צילום מסך",contentScale=ContentScale.Fit,
                onSuccess={ result ->
                    val d=result.result.drawable
                    if (d.intrinsicHeight>0) aspect=d.intrinsicWidth.toFloat()/d.intrinsicHeight
                },modifier=Modifier.fillMaxSize().graphicsLayer {
                    scaleX=zoom.scale
                    scaleY=zoom.scale
                    translationX=zoom.offset.x
                    translationY=zoom.offset.y
                })
        }
        Row(Modifier.align(Alignment.TopStart).padding(8.dp)
            .background(Color.Black.copy(alpha=0.76f),RoundedCornerShape(24.dp))) {
            TextButton(onClick=info) { Text("מידע",color=Color.White) }
            TextButton(onClick={ toggle(Offset(frame.width/2f,frame.height/2f)) }) {
                Text(if (zoom.scale>1f) "איפוס" else "הגדל",color=Color.White)
            }
        }
    }
}

internal fun photoDetails(context:Context,id:Long):Map<String,String> {
    val fields=linkedMapOf<String,String>()
    val columns=mutableListOf(Media.DISPLAY_NAME,Media.DATE_TAKEN,Media.DATE_ADDED,Media.WIDTH,
        Media.HEIGHT,Media.SIZE,Media.MIME_TYPE,Media.BUCKET_DISPLAY_NAME)
    if (Build.VERSION.SDK_INT>=29) columns.add(Media.RELATIVE_PATH)
    context.contentResolver.query(Scanner.uri(id),columns.toTypedArray(),null,null,null)?.use { c ->
        if (c.moveToFirst()) {
            fun value(key:String)=c.getColumnIndex(key).takeIf { it>=0 }?.let { c.getString(it) }?.takeIf { it.isNotBlank() }
            value(Media.DISPLAY_NAME)?.let { fields["שם הקובץ"]=it }
            val taken=value(Media.DATE_TAKEN)?.toLongOrNull()?.takeIf { it>0 }
            val date=taken ?: value(Media.DATE_ADDED)?.toLongOrNull()?.takeIf { it>0 }?.times(1000L)
            if (date!=null) fields[if (taken==null) "נוסף לגלריה" else "מועד הצילום"]=
                SimpleDateFormat("dd/MM/yyyy  HH:mm:ss",Locale.UK).format(Date(date))
            var w=value(Media.WIDTH)?.toIntOrNull() ?: 0
            var h=value(Media.HEIGHT)?.toIntOrNull() ?: 0
            var bytes=value(Media.SIZE)?.toLongOrNull() ?: 0L
            if (bytes<=0 || w<=0 || h<=0) {
                try {
                    context.contentResolver.openFileDescriptor(Scanner.uri(id),"r")?.use { fd ->
                        if (bytes<=0) bytes=fd.statSize
                        if (w<=0 || h<=0) {
                            val opts=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
                            android.graphics.BitmapFactory.decodeFileDescriptor(fd.fileDescriptor,null,opts)
                            w=opts.outWidth
                            h=opts.outHeight
                        }
                    }
                } catch (_:Exception) { /* Keep all fields already supplied by MediaStore. */ }
            }
            if (w>0 && h>0) fields["רוחב × גובה"]="\u200E$w × $h px"
            if (bytes>0) fields["גודל הקובץ"]=Formatter.formatFileSize(context,bytes)
            value(Media.MIME_TYPE)?.let { fields["סוג הקובץ"]=it }
            val path=if (Build.VERSION.SDK_INT>=29) value(Media.RELATIVE_PATH) else null
            (path ?: value(Media.BUCKET_DISPLAY_NAME))?.let { fields["תיקייה"]=it }
        }
    }
    return fields
}

@Composable
internal fun PhotoInfo(id:Long,topics:List<String>,close:()->Unit) {
    val context=LocalContext.current
    var items by remember(id) { mutableStateOf<Map<String,String>?>(null) }
    LaunchedEffect(id) {
        items=withContext(Dispatchers.IO) {
            val data=linkedMapOf<String,String>()
            try { data.putAll(photoDetails(context,id)) } catch (_:Exception) { }
            if (data.isEmpty()) data["גלריה"]="פרטי הקובץ אינם זמינים כרגע"
            val row=Db.get(context).dao().one(id)
            if (row!=null) {
                data.putIfAbsent("שם הקובץ",row.name)
                val app=row.sourceApp ?: Scanner.sourceApp(row.name)
                if (app!=null) data["אפליקציה לפי שם הקובץ"]=app
                row.source?.let { data[if (Articles.known(it)) "פרסום שזוהה" else "אתר שהוזכר"]=it }
                val tags=if (row.userCat!=null) listOf(row.userCat) else topics.ifEmpty { listOfNotNull(row.category,row.secondary) }
                if (tags.isNotEmpty()) data["נושאים"]=tags.mapNotNull { Articles.title(it) }.distinct().joinToString(" · ")
                data["מצב הסריקה"]=when {
                    row.failed -> "הסריקה לא הושלמה"
                    row.deepDone -> "הושלמה סריקה מורחבת"
                    row.scanned -> "הושלמה סריקה לטינית"
                    else -> "ממתין לסריקה"
                }
            }
            data
        }
    }
    AlertDialog(onDismissRequest=close,title={ Text("מידע על הצילום") },text={
        SelectionContainer {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                if (items==null) Text("טוען…")
                items?.forEach { (label,value) ->
                    Text(label,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                    Text(value,modifier=Modifier.padding(bottom=12.dp))
                }
            }
        }
    },confirmButton={ TextButton(onClick=close) { Text("סגור") } })
}
