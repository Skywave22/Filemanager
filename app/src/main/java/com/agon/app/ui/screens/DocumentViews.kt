package com.agon.app.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import android.util.Xml
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import com.agon.app.data.*
import com.agon.app.ui.components.*
import java.io.ByteArrayInputStream
import java.io.File
import java.io.StringReader
import java.io.StringWriter
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.xmlpull.v1.XmlPullParser

private val prettyJson=Json {prettyPrint=true}

/** Only parse markup for presentation. Do not resolve DTDs, external entities or URLs. */
private fun formatXml(source:String):String {
    require(!source.contains("<!DOCTYPE",true) && !source.contains("<!ENTITY",true))
    val parser=Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,false)
        setInput(StringReader(source))
    }
    val output=StringWriter()
    val writer=Xml.newSerializer().apply {
        setOutput(output)
        setFeature("http://xmlpull.org/v1/doc/features.html#indent-output",true)
    }
    while(true) {
        require(parser.depth<=100 && output.buffer.length<1_000_000)
        when(parser.nextToken()) {
            XmlPullParser.END_DOCUMENT -> break
            XmlPullParser.START_TAG -> {
                writer.startTag(null,parser.name)
                repeat(parser.attributeCount) {i->writer.attribute(null,parser.getAttributeName(i),parser.getAttributeValue(i))}
            }
            XmlPullParser.END_TAG -> writer.endTag(null,parser.name)
            XmlPullParser.TEXT -> if (!parser.isWhitespace) writer.text(parser.text)
            XmlPullParser.CDSECT -> writer.cdsect(parser.text)
            XmlPullParser.COMMENT -> writer.comment(parser.text)
            XmlPullParser.ENTITY_REF -> writer.entityRef(parser.name)
            XmlPullParser.DOCDECL -> error("Document declarations aren’t supported")
        }
    }
    writer.flush()
    return output.toString().trim()
}

@Composable
internal fun DocumentView(ext:String, source:String, shortened:Boolean) {
    val webpage=ext=="html" || ext=="htm"
    val structured=ext=="json" || ext=="xml"
    var tab by rememberSaveable {mutableIntStateOf(0)}
    val formatted by produceState<Result<String>?>(null,source,ext) {
        if (structured && !shortened) value=withContext(Dispatchers.Default) {
            runCatching {
                val clean=source.removePrefix("\uFEFF")
                if(ext=="xml") formatXml(clean) else {
                    var quoted=false;var escape=false;var depth=0
                    for(c in clean) {
                        if (escape) {escape=false;continue}
                        if (quoted && c=='\\') escape=true
                        else if(c=='"') quoted=!quoted
                        else if(!quoted && (c=='{' || c=='[')) require(++depth<=80)
                        else if(!quoted && (c=='}' || c==']')) depth--
                    }
                    prettyJson.encodeToString(JsonElement.serializer(),prettyJson.parseToJsonElement(clean))
                }
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if ((structured || webpage) && !shortened) Box(Modifier.padding(horizontal=18.dp,vertical=9.dp)) {
            Segment(if(webpage) listOf("Reader","Layout","Source") else listOf("Formatted","Source"),tab) {tab=it}
        }
        if(shortened) Text("Preview limited to the first 256K characters",Modifier.padding(horizontal=20.dp,vertical=8.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
        if (webpage && tab==0 && !shortened) HtmlReader(source)
        else if (webpage && tab==1 && !shortened) OfflineHtml(source)
        else if (tab==0 && structured && !shortened && formatted==null) Loading()
        else {
            if (tab==0 && formatted?.isFailure==true) Text("Couldn’t format this ${ext.uppercase()}. Showing source.",Modifier.padding(horizontal=20.dp,vertical=5.dp),style=fonts.bodySmall,color=colors.tertiary)
            val display=(if(tab==0) formatted?.getOrNull() ?: source else source).ifEmpty {"Empty document"}
            val blocks=remember(display) {display.chunked(6000)}
            key(tab,source) {
                SelectionContainer {
                    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(20.dp)) {
                        items(blocks.size) {i-> Text(blocks[i],fontFamily=FontFamily.Monospace,fontSize=14.sp,lineHeight=22.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun HtmlReader(source:String) {
    val fg=colors.onSurface.toArgb()
    val styled by produceState<CharSequence?>(null,source) {
        value=withContext(Dispatchers.Default) {
            val body=source.replace(Regex("(?is)<(head|script|style)\\b[^>]*>.*?</\\1\\s*>"),"")
            runCatching {android.text.Html.fromHtml(body,android.text.Html.FROM_HTML_MODE_LEGACY)}.getOrNull()
                ?.takeIf {it.isNotBlank()} ?: "No readable text. Switch to Layout or Source."
        }
    }
    if(styled==null) Loading()
    else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=10.dp)) {
        AndroidView(factory={context -> TextView(context).apply {textSize=17f;setLineSpacing(0f,1.18f);setTextIsSelectable(true);linksClickable=false}},
            modifier=Modifier.fillMaxWidth(),update={it.setTextColor(fg);it.text=styled})
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfflineHtml(source:String) {
    val html=remember(source) {
        val policy="<meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'\">" +
            "<meta name='viewport' content='width=device-width, initial-scale=1'><style>body{overflow-wrap:anywhere;padding:10px}img{max-width:100%}</style>"
        Base64.encodeToString((policy+source).toByteArray(), Base64.NO_WRAP)
    }
    AndroidView(modifier=Modifier.fillMaxSize().padding(horizontal=14.dp,vertical=6.dp).clip(corners),factory={context ->
        try {
            WebView(context).apply {
                settings.apply {
                    javaScriptEnabled=false; allowFileAccess=false;allowContentAccess=false
                    blockNetworkLoads=true;domStorageEnabled=false;cacheMode=WebSettings.LOAD_NO_CACHE
                    builtInZoomControls=true;displayZoomControls=false
                }
                webViewClient=object:WebViewClient() {
                    override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
                    override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse? =
                        if(request.url.scheme=="data") null else WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(byteArrayOf()))
                }
                setDownloadListener {_,_,_,_,_->}
                loadData(html,"text/html","base64")
            }
        } catch (_:RuntimeException) {
            TextView(context).apply {text=android.text.Html.fromHtml(source,android.text.Html.FROM_HTML_MODE_LEGACY);setTextIsSelectable(true)}
        }
    },onRelease={view -> (view as? WebView)?.destroy()})
}

private data class PackageDetails(val name:String,val icon:Bitmap?,val attributes:List<Pair<String,String>>,val permissions:List<String>,val signatures:List<String>)

@Suppress("DEPRECATION")
private fun packageDetails(context:Context,file:File):PackageDetails {
    val pm=context.packageManager
    val flags=PackageManager.GET_PERMISSIONS or if(Build.VERSION.SDK_INT>=28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val info=pm.getPackageArchiveInfo(file.absolutePath,flags) ?: pm.getPackageArchiveInfo(file.absolutePath,PackageManager.GET_PERMISSIONS)
        ?: error("Unreadable package")
    val app=info.applicationInfo
    app?.sourceDir=file.absolutePath;app?.publicSourceDir=file.absolutePath
    val name=runCatching {app?.loadLabel(pm)?.toString()}.getOrNull() ?: info.packageName
    val icon=runCatching {app?.loadIcon(pm)?.toBitmap(144,144)}.getOrNull()
    val version=if(Build.VERSION.SDK_INT>=28) info.longVersionCode else info.versionCode.toLong()
    val certificates=if(Build.VERSION.SDK_INT>=28) info.signingInfo?.apkContentsSigners else info.signatures
    val records=buildList {
        add("Package" to info.packageName);add("Version" to (info.versionName ?: "Not specified"));add("Version code" to version.toString())
        if(app!=null) {add("Minimum SDK" to app.minSdkVersion.toString());add("Target SDK" to app.targetSdkVersion.toString())}
        add("File size" to sizeText(file.length()));add("Modified" to dateText(file.lastModified()))
    }
    val digests=certificates.orEmpty().map { cert ->
        MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).joinToString(":") { (it.toInt() and 255).toString(16).uppercase().padStart(2,'0') }
    }
    return PackageDetails(name,icon,records,info.requestedPermissions.orEmpty().distinct().sorted(),digests)
}

@Composable
internal fun ApkViewer(file:File, browse:()->Unit) {
    val context=LocalContext.current.applicationContext
    val result by produceState<Result<PackageDetails>?>(null,file) {
        value=withContext(Dispatchers.IO) {runCatching {packageDetails(context,file)}}
    }
    val data=result?.getOrNull()
    when {
        result==null -> Loading()
        data==null -> EmptyState(Art.Error,"APK information unavailable","Android couldn’t read the package manifest. You can still try browsing its files.","Browse archive",browse)
        else -> LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=22.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(21.dp),verticalAlignment=Alignment.CenterVertically) {
                    data.icon?.let { Image(it.asImageBitmap(),null,Modifier.size(57.dp)) } ?: Icon(Icons.Outlined.Android,null,Modifier.size(52.dp),colors.primary)
                    Spacer(Modifier.width(15.dp))
                    Column {
                        Text(data.name,style=fonts.headlineSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                        Text("Android package",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                    }
                }
                GroupCard { SelectionContainer { Column(Modifier.padding(horizontal=16.dp,vertical=8.dp)) { data.attributes.forEach {Detail(it.first,it.second)} } } }
                SolidButton("Browse archive",Modifier.fillMaxWidth().padding(20.dp),icon=Icons.Outlined.FolderZip,click=browse)
            }
            if(data.signatures.isNotEmpty()) item {
                Section("Signer SHA-256")
                GroupCard {SelectionContainer {Text(data.signatures.joinToString("\n\n"),Modifier.padding(15.dp),style=fonts.bodySmall,fontFamily=FontFamily.Monospace)}}
            }
            item {Spacer(Modifier.height(10.dp));Section("Requested permissions (${data.permissions.size})")}
            items(data.permissions) {permission -> Text(permission,Modifier.fillMaxWidth().padding(horizontal=21.dp,vertical=6.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant) }
        }
    }
}
