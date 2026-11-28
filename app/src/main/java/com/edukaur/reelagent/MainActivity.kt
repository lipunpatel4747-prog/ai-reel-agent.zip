package com.edukaur.reelagent

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val G = "https://generativelanguage.googleapis.com/v1beta"
    private val IG = "https://graph.facebook.com/v25.0"
    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }
    private val fields = LinkedHashMap<String, EditText>()
    private lateinit var topic: EditText
    private lateinit var caption: EditText
    private lateinit var logView: TextView
    private lateinit var video: VideoView
    private lateinit var uploadBtn: Button
    private lateinit var genBtn: Button
    private lateinit var autoSw: Switch

    private fun v(k: String) = fields[k]?.text.toString().trim()
    private fun say(s: String) = runOnUiThread { logView.text = s }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply { text = "AI Reel Agent"; textSize = 22f })
        field(root, "gemini_key", "Gemini API key", "", true)
        field(root, "ig_id", "Instagram User ID", "", false)
        field(root, "ig_token", "Instagram access token", "", true)
        field(root, "text_model", "Text model", "gemini-2.5-flash", false)
        field(root, "video_model", "Veo model", "veo-3.1-fast-generate-preview", false)
        field(root, "niche", "Niche (e.g. AI tools, motivation)", "AI tools aur productivity", false)
        root.addView(Button(this).apply {
            text = "Save settings"
            setOnClickListener {
                prefs.edit().apply { fields.forEach { (k, e) -> putString(k, e.text.toString().trim()) } }.apply()
                Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show()
            }
        })
        topic = EditText(this).apply { hint = "Topic (khali chhodo, AI khud chunega)" }
        root.addView(topic)
        autoSw = Switch(this).apply {
            text = "Auto-upload (bina approve ke seedha post)"
            isChecked = prefs.getBoolean("auto", false)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("auto", on).apply() }
        }
        root.addView(autoSw)
        genBtn = Button(this).apply { text = "Create video"; setOnClickListener { generate() } }
        root.addView(genBtn)
        logView = TextView(this).apply { text = "Status: ready"; setPadding(0, pad, 0, pad) }
        root.addView(logView)
        video = VideoView(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(-1, (420 * resources.displayMetrics.density).toInt())
        }
        root.addView(video)
        caption = EditText(this).apply { hint = "Caption (edit kar sakte ho)" }
        root.addView(caption)
        uploadBtn = Button(this).apply {
            text = "Approve and upload to Instagram"
            isEnabled = false
            setOnClickListener { confirmUpload() }
        }
        root.addView(uploadBtn)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun field(root: LinearLayout, key: String, hint: String, def: String, secret: Boolean) {
        val e = EditText(this).apply {
            this.hint = hint
            setText(prefs.getString(key, def))
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        fields[key] = e
        root.addView(e)
    }

    private fun http(url: String, method: String = "GET", headers: Map<String, String> = emptyMap(), body: ByteArray? = null): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 30000
        c.readTimeout = 120000
        headers.forEach { (k, x) -> c.setRequestProperty(k, x) }
        if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body) } }
        val code = c.responseCode
        val s = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
        return code to s
    }

    private fun generate() {
        val key = v("gemini_key")
        if (key.isEmpty()) { say("Gemini key daalo"); return }
        runOnUiThread { genBtn.isEnabled = false; uploadBtn.isEnabled = false }
        thread {
            try {
                val jh = mapOf("x-goog-api-key" to key, "Content-Type" to "application/json")
                say("1/3 Script ban rahi hai...")
                val sub = if (topic.text.isBlank()) "a fresh, viral-worthy topic that you pick yourself (niche: ${v("niche")})" else topic.text.toString()
                val ask = "Make one 8-second vertical Instagram Reel about: $sub. " +
                    "Return JSON with keys video_prompt (detailed English Veo prompt with visuals, camera, and one short spoken Hinglish line in quotes) " +
                    "and caption (Hinglish caption with 5 hashtags)."
                val body = JSONObject()
                    .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", ask)))))
                    .put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
                val (c, r) = http("$G/models/${v("text_model")}:generateContent", "POST", jh, body.toString().toByteArray())
                if (c != 200) { say("Gemini error $c: $r"); return@thread }
                val txt = JSONObject(r).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
                val j = JSONObject(txt)
                val vp = j.getString("video_prompt")

                say("2/3 Veo video bana raha hai (2-5 min)...")
                val vb = JSONObject()
                    .put("instances", JSONArray().put(JSONObject().put("prompt", vp)))
                    .put("parameters", JSONObject().put("aspectRatio", "9:16"))
                val (c2, r2) = http("$G/models/${v("video_model")}:predictLongRunning", "POST", jh, vb.toString().toByteArray())
                if (c2 != 200) { say("Veo error $c2: $r2"); return@thread }
                val op = JSONObject(r2).getString("name")
                var uri: String? = null
                for (i in 1..60) {
                    Thread.sleep(10000)
                    val (_, rs) = http("$G/$op", "GET", mapOf("x-goog-api-key" to key))
                    val o = JSONObject(rs)
                    if (o.optBoolean("done")) {
                        if (o.has("error")) { say("Veo failed: ${o.getJSONObject("error")}"); return@thread }
                        uri = o.getJSONObject("response").getJSONObject("generateVideoResponse")
                            .getJSONArray("generatedSamples").getJSONObject(0).getJSONObject("video").getString("uri")
                        break
                    }
                    say("2/3 Veo chal raha hai... (${i * 10}s)")
                }
                if (uri == null) { say("Timeout: video ready nahi hui"); return@thread }

                say("3/3 Video download ho rahi hai...")
                val f = File(cacheDir, "reel.mp4")
                val dc = URL(uri).openConnection() as HttpURLConnection
                dc.setRequestProperty("x-goog-api-key", key)
                dc.inputStream.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                runOnUiThread {
                    video.visibility = View.VISIBLE
                    video.setMediaController(MediaController(this).also { it.setAnchorView(video) })
                    video.setVideoURI(Uri.fromFile(f))
                    video.start()
                    caption.setText(j.optString("caption"))
                    uploadBtn.isEnabled = true
                    logView.text = "Video ready. Preview dekho, phir Approve dabao."
                    if (autoSw.isChecked) { logView.text = "Auto-upload shuru..."; upload() }
                }
            } catch (e: Exception) {
                say("Error: ${e.message}")
            } finally {
                runOnUiThread { genBtn.isEnabled = true }
            }
        }
    }

    private fun confirmUpload() {
        AlertDialog.Builder(this)
            .setTitle("Instagram par upload?")
            .setMessage("Ye video aapke account par Reel ban kar post ho jayegi.")
            .setPositiveButton("Haan, upload") { _, _ -> upload() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun upload() {
        val tok = v("ig_token"); val id = v("ig_id")
        val f = File(cacheDir, "reel.mp4")
        if (tok.isEmpty() || id.isEmpty() || !f.exists()) { say("IG ID/token ya video missing"); return }
        runOnUiThread { uploadBtn.isEnabled = false }
        thread {
            try {
                say("Upload: container ban raha hai...")
                val (c1, r1) = http("$IG/$id/media?media_type=REELS&upload_type=resumable&caption=${enc(caption.text.toString())}&access_token=${enc(tok)}", "POST")
                if (c1 != 200) { say("IG error $c1: $r1"); return@thread }
                val j1 = JSONObject(r1)
                val cid = j1.getString("id")
                val uri = j1.optString("uri", "https://rupload.facebook.com/ig-api-upload/v25.0/$cid")

                say("Upload: video bheji ja rahi hai...")
                val c = URL(uri).openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.setFixedLengthStreamingMode(f.length())
                c.setRequestProperty("Authorization", "OAuth $tok")
                c.setRequestProperty("offset", "0")
                c.setRequestProperty("file_size", f.length().toString())
                f.inputStream().use { i -> c.outputStream.use { o -> i.copyTo(o) } }
                val uc = c.responseCode
                if (uc != 200) { say("Upload error $uc: ${c.errorStream?.bufferedReader()?.readText()}"); return@thread }

                var ok = false
                for (i in 1..40) {
                    Thread.sleep(5000)
                    val (_, rs) = http("$IG/$cid?fields=status_code&access_token=${enc(tok)}")
                    val st = JSONObject(rs).optString("status_code")
                    say("Instagram processing: $st")
                    if (st == "FINISHED") { ok = true; break }
                    if (st == "ERROR" || st == "EXPIRED") { say("IG processing failed: $rs"); return@thread }
                }
                if (!ok) { say("Processing timeout, thodi der baad dobara try karo"); return@thread }
                val (c3, r3) = http("$IG/$id/media_publish?creation_id=$cid&access_token=${enc(tok)}", "POST")
                say(if (c3 == 200) "Published! Reel live ho gayi." else "Publish error $c3: $r3")
            } catch (e: Exception) {
                say("Error: ${e.message}")
            }
        }
    }
}
