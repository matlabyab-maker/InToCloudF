package com.intocloudf

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import org.json.JSONArray
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.util.Date
import java.util.UUID

class MainActivity : Activity() {
    private lateinit var accountInput: EditText
    private lateinit var workerInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var fileLabel: TextView
    private lateinit var statusView: TextView
    private var selectedUri: Uri? = null
    private var selectedName: String? = null
    private var selectedSize: Long = 0
    private var pendingVersionId: String? = null
    private var pendingExpectedBindingCount: Int = 0
    private var pendingExpectedBindings: Set<String> = emptySet()
    private var pendingUploadedBindingCount: Int = -1
    private var pendingConfigVerified: Boolean = false
    private var connected = false
    private var pendingSaveBytes: ByteArray? = null
    private val createScriptFile = 4102

    // keep_bindings expects binding TYPE names, not binding objects and not the
    // special upload-only type "inherit". Build the list from this Worker’s actual
    // configuration so we do not send unsupported or irrelevant types to Cloudflare.

    private val pickFile = 4101

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 20, 20, 20)
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val title = TextView(this).apply {
            text = "InToCloudF"
            textSize = 26f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 18)
        }
        content.addView(title)

        accountInput = field("Cloudflare Account ID")
        workerInput = field("Worker Name")
        tokenInput = field("Cloudflare API Token").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        content.addView(accountInput)
        content.addView(workerInput)
        content.addView(tokenInput)

        content.addView(actionButton("Connect") { connectToCloudflare() })

        fileLabel = TextView(this).apply {
            text = "No index.js selected"
            textSize = 14f
            setPadding(4, 16, 4, 8)
        }
        content.addView(fileLabel)

        content.addView(actionButton("Select index.js") { chooseFile() })
        content.addView(actionButton("File Info") { showFileInfo() })
        content.addView(actionButton("Save Current index.js") { saveCurrentWorkerScript() })
        content.addView(actionButton("Replace") { uploadNewVersion() })
        content.addView(actionButton("Deploy") { deployPendingVersion() })

        statusView = TextView(this).apply {
            text = "Status: Not connected"
            textSize = 14f
            setPadding(8, 18, 8, 18)
        }
        content.addView(statusView)
        setContentView(page)
    }

    private fun field(hintText: String): EditText =
        EditText(this).apply {
            hint = hintText
            setSingleLine(true)
            textSize = 16f
            setPadding(12, 8, 12, 8)
        }

    private fun actionButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 16f
            setOnClickListener { action() }
            contentDescription = label
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 5, 0, 5) }
        }

    private fun values(): Triple<String, String, String>? {
        val account = accountInput.text.toString().trim()
        val worker = workerInput.text.toString().trim()
        val token = tokenInput.text.toString().trim()
        if (account.isEmpty() || worker.isEmpty() || token.isEmpty()) {
            showStatus("Enter Account ID, Worker Name and API Token.")
            return null
        }
        if (!account.matches(Regex("[a-fA-F0-9]{32}"))) {
            showStatus("Account ID must contain 32 hexadecimal characters.")
            return null
        }
        return Triple(account, worker, token)
    }

    private fun chooseFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, pickFile)
    }

    @Deprecated("Legacy activity result used for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickFile && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val name = queryDisplayName(uri)
            if (name != "index.js") {
                showStatus("Please select a file named exactly index.js.")
                return
            }
            val size = contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            if (size <= 0L || size > 2L * 1024L * 1024L) {
                showStatus("Could not read file size or file exceeds 2 MB.")
                return
            }
            selectedUri = uri
            selectedName = name
            selectedSize = size
            pendingVersionId = null
            pendingExpectedBindingCount = 0
            pendingUploadedBindingCount = -1
            pendingConfigVerified = false
            fileLabel.text = "Selected: index.js (${formatBytes(size)})"
            showStatus("index.js selected. Connect before Replace.")
        } else if (requestCode == createScriptFile && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val bytes = pendingSaveBytes
            if (bytes == null) {
                showStatus("No downloaded Worker file is waiting to be saved.")
                return
            }
            try {
                contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                    ?: throw Exception("Could not open the selected destination.")
                pendingSaveBytes = null
                showStatus("SAVE SUCCESSFUL\\nCurrent Cloudflare Worker source saved as index.js\\nSize: ${formatBytes(bytes.size.toLong())}")
            } catch (e: Exception) {
                showStatus("SAVE FAILED\\n${e.message ?: "Could not write the file."}")
            }
        } else if (requestCode == createScriptFile && resultCode != RESULT_OK) {
            pendingSaveBytes = null
            showStatus("Save cancelled. Cloudflare Worker was not changed.")
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        val cursor = contentResolver.query(uri, null, null, null, null) ?: return null
        cursor.use {
            val index = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && it.moveToFirst()) return it.getString(index)
        }
        return null
    }

    private fun connectToCloudflare() {
        val v = values() ?: return
        val (account, worker, token) = v
        runTask("Connecting to Cloudflare...") {
            val url = apiUrl(account, "workers/scripts/$worker/versions?per_page=5")
            val json = requestJson("GET", url, token)
            val result = json.optJSONObject("result")
            val versions = result?.optJSONArray("result") ?: result?.optJSONArray("versions")
            if (json.optBoolean("success") != true) {
                throw Exception(apiError(json))
            }
            connected = true
            val count = versions?.length() ?: 0
            showStatus("Connected. Worker: $worker. Version records found: $count.")
        }
    }

    private fun saveCurrentWorkerScript() {
        val v = values() ?: return
        val (account, worker, token) = v
        runTask("Downloading current index.js from Cloudflare...") {
            val url = apiUrl(account, "workers/scripts/$worker/content/v2")
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 20000
            conn.readTimeout = 60000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/javascript, text/plain, */*")
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val responseBytes = stream?.use { it.readBytes() } ?: ByteArray(0)
                if (code !in 200..299) {
                    val detail = try {
                        apiError(JSONObject(String(responseBytes, Charsets.UTF_8)), code)
                    } catch (_: Exception) {
                        "HTTP $code: ${String(responseBytes, Charsets.UTF_8).take(500)}"
                    }
                    throw Exception(detail)
                }
                if (responseBytes.isEmpty()) {
                    throw Exception("Cloudflare returned an empty script. No file was saved.")
                }
                pendingSaveBytes = responseBytes
                runOnUiThread {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/javascript"
                        putExtra(Intent.EXTRA_TITLE, "index.js")
                    }
                    startActivityForResult(intent, createScriptFile)
                    showStatus("Downloaded current Worker source (${formatBytes(responseBytes.size.toLong())}). Choose where to save index.js.")
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun showFileInfo() {
        val local = selectedUri
        val v = values()
        if (local == null) {
            showStatus("Select index.js first to see local file information.")
            return
        }
        val localInfo = "Local file: index.js\nSize: ${formatBytes(selectedSize)}"
        if (v == null || !connected) {
            showStatus("$localInfo\nCloudflare: Not connected.")
            return
        }
        val (account, worker, token) = v
        runTask("Reading file and version information...") {
            val url = apiUrl(account, "workers/scripts/$worker/versions?per_page=5")
            val json = requestJson("GET", url, token)
            if (!json.optBoolean("success")) throw Exception(apiError(json))
            val result = json.optJSONObject("result")
            val arr = result?.optJSONArray("result") ?: JSONArray()
            val info = StringBuilder(localInfo)
            info.append("\nWorker: ").append(worker)
                .append("\nCloudflare versions returned: ").append(arr.length())
            for (i in 0 until minOf(arr.length(), 5)) {
                val item = arr.optJSONObject(i) ?: continue
                val meta = item.optJSONObject("metadata")
                info.append("\n\nVersion ").append(i + 1)
                    .append("\nID: ").append(item.optString("id", "not provided"))
                    .append("\nCreated: ").append(meta?.optString("created_on", "not provided") ?: "not provided")
                    .append("\nSource: ").append(meta?.optString("source", "not provided") ?: "not provided")
            }
            showStatus(info.toString())
        }
    }

    private fun uploadNewVersion() {
        val v = values() ?: return
        val uri = selectedUri
        if (uri == null || selectedName != "index.js") {
            showStatus("Select the correct index.js file first.")
            return
        }
        val (account, worker, token) = v
        runTask("Checking existing Worker configuration before upload...") {
            // Read the current configuration first. Secret values are deliberately redacted by
            // Cloudflare; keep_bindings is used so Cloudflare retains them server-side.
            val settingsJson = requestJson(
                "GET", apiUrl(account, "workers/scripts/$worker/settings"), token
            )
            if (!settingsJson.optBoolean("success")) {
                throw Exception("Could not read existing Worker settings. Upload cancelled to protect configuration. ${apiError(settingsJson)}")
            }
            val settingsResult = settingsJson.optJSONObject("result")
                ?: throw Exception("Cloudflare returned no Worker settings. Upload cancelled.")
            val settings = settingsResult.optJSONObject("settings") ?: settingsResult
            val existingBindings = settings.optJSONArray("bindings")
                ?: settingsResult.optJSONArray("bindings")
                ?: throw Exception("Cloudflare did not return the existing bindings list. Upload cancelled to avoid configuration loss.")
            pendingExpectedBindingCount = existingBindings.length()
            pendingExpectedBindings = buildSet {
                for (i in 0 until existingBindings.length()) {
                    val binding = existingBindings.optJSONObject(i) ?: continue
                    add("${binding.optString("name", "")}|${binding.optString("type", "")}")
                }
            }

            val bindingTypesToKeep = linkedSetOf<String>()
            for (i in 0 until existingBindings.length()) {
                val binding = existingBindings.optJSONObject(i) ?: continue
                val type = binding.optString("type", "").trim()
                if (type.isNotEmpty() && !type.equals("inherit", ignoreCase = true)) {
                    bindingTypesToKeep.add(type)
                }
            }

            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw Exception("Could not read selected file.")
            if (bytes.size > 2 * 1024 * 1024) throw Exception("index.js exceeds 2 MB.")
            val boundary = "----InToCloudF${UUID.randomUUID().toString().replace("-", "")}"
            val body = ByteArrayOutputStream()
            writeText(body, "--$boundary\r\n")
            writeText(body, "Content-Disposition: form-data; name=\"metadata\"\r\n")
            writeText(body, "Content-Type: application/json; charset=utf-8\r\n\r\n")
            val metadata = JSONObject()
                .put("main_module", "index.js")
                .put("keep_bindings", JSONArray(bindingTypesToKeep.toList()))
                .put("annotations", JSONObject().put("workers/message", "Uploaded by InToCloudF - existing bindings preserved"))

            // Preserve runtime compatibility settings when Cloudflare returns them.
            if (settings.has("compatibility_date")) metadata.put("compatibility_date", settings.get("compatibility_date"))
            if (settings.has("compatibility_flags")) metadata.put("compatibility_flags", settings.get("compatibility_flags"))
            if (settings.has("usage_model")) metadata.put("usage_model", settings.get("usage_model"))
            if (settings.has("limits") && settings.get("limits") is JSONObject) metadata.put("limits", settings.getJSONObject("limits"))
            if (settings.has("placement") && settings.get("placement") is JSONObject) metadata.put("placement", settings.getJSONObject("placement"))

            writeText(body, metadata.toString() + "\r\n")
            writeText(body, "--$boundary\r\n")
            writeText(body, "Content-Disposition: form-data; name=\"index.js\"; filename=\"index.js\"\r\n")
            writeText(body, "Content-Type: application/javascript+module\r\n\r\n")
            body.write(bytes)
            writeText(body, "\r\n--$boundary--\r\n")

            val conn = URL(apiUrl(account, "workers/scripts/$worker/versions")).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 20000
            conn.readTimeout = 30000
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.setRequestProperty("Accept", "application/json")
            conn.outputStream.use { it.write(body.toByteArray()) }
            val response = readResponse(conn)
            val json = JSONObject(response)
            if (conn.responseCode !in 200..299 || !json.optBoolean("success")) {
                throw Exception(apiError(json, conn.responseCode))
            }
            val result = json.optJSONObject("result") ?: throw Exception("Cloudflare did not return version details.")
            val id = result.optString("id")
            if (id.isBlank() || id == "null") throw Exception("Cloudflare did not return a version ID.")
            var resources = result.optJSONObject("resources")
            var uploadedBindings = resources?.optJSONArray("bindings")
            if (uploadedBindings == null) {
                // Some API responses omit resource details from the upload response.
                // Fetch the staged version directly before allowing deployment.
                val versionDetails = requestJson(
                    "GET", apiUrl(account, "workers/scripts/$worker/versions/$id"), token
                )
                val versionResult = versionDetails.optJSONObject("result")
                resources = versionResult?.optJSONObject("resources")
                uploadedBindings = resources?.optJSONArray("bindings")
            }
            pendingUploadedBindingCount = uploadedBindings?.length() ?: -1
            val uploadedBindingKeys = mutableSetOf<String>()
            if (uploadedBindings != null) {
                for (i in 0 until uploadedBindings.length()) {
                    val binding = uploadedBindings.optJSONObject(i) ?: continue
                    uploadedBindingKeys.add("${binding.optString("name", "")}|${binding.optString("type", "")}")
                }
            }
            val missingBindings = pendingExpectedBindings.filterNot { uploadedBindingKeys.contains(it) }
            pendingConfigVerified = uploadedBindings != null && missingBindings.isEmpty()
            pendingVersionId = id
            val bindingReport = if (pendingUploadedBindingCount >= 0) {
                "\nBindings before upload: $pendingExpectedBindingCount\nBindings in new version: $pendingUploadedBindingCount\nMissing bindings: ${missingBindings.size}\nConfiguration check: ${if (pendingConfigVerified) "PASSED" else "WARNING - binding mismatch"}"
            } else {
                "\nBindings before upload: $pendingExpectedBindingCount\nNew version binding details: not returned by Cloudflare\nConfiguration check: NOT VERIFIED"
            }
            showStatus("Replace successful. New version uploaded but NOT deployed.\nVersion ID: $id$bindingReport\nSecrets are retained by Cloudflare; secret values are never displayed.\nPress Deploy only after checking the report.")
            conn.disconnect()
        }
    }

    private fun deployPendingVersion() {
        val v = values() ?: return
        val versionId = pendingVersionId
        if (versionId.isNullOrBlank()) {
            showStatus("No pending version. Select index.js and press Replace first.")
            return
        }
        if (!pendingConfigVerified) {
            showStatus("DEPLOY BLOCKED\nThe new version's bindings could not be verified against the previous configuration. Do not deploy this version. Check Cloudflare settings and upload again.")
            return
        }
        val (account, worker, token) = v
        runTask("Deploying version to 100% of traffic...") {
            val payload = JSONObject()
                .put("strategy", "percentage")
                .put("versions", JSONArray().put(
                    JSONObject().put("percentage", 100).put("version_id", versionId)
                ))
            val url = apiUrl(account, "workers/scripts/$worker/deployments")
            val json = requestJson("POST", url, token, payload.toString())
            if (!json.optBoolean("success")) throw Exception(apiError(json))
            val deployment = json.optJSONObject("result")
            val deploymentId = deployment?.optString("id", "not provided") ?: "not provided"
            pendingVersionId = null
            showStatus("DEPLOY SUCCESSFUL\nWorker: $worker\nVersion ID: $versionId\nDeployment ID: $deploymentId\nConfiguration preservation check: PASSED\nBindings preserved: $pendingUploadedBindingCount")
        }
    }

    private fun apiUrl(account: String, path: String): String =
        "https://api.cloudflare.com/client/v4/accounts/$account/$path"

    private fun requestJson(method: String, url: String, token: String, body: String? = null): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20000
        conn.readTimeout = 30000
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Accept", "application/json")
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val response = readResponse(conn)
        val code = conn.responseCode
        conn.disconnect()
        val json = JSONObject(response)
        if (code !in 200..299) throw Exception(apiError(json, code))
        return json
    }

    private fun readResponse(conn: HttpURLConnection): String {
        val stream: InputStream? = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "{}"
    }

    private fun apiError(json: JSONObject, code: Int = -1): String {
        val errors = json.optJSONArray("errors")
        val details = if (errors != null && errors.length() > 0) {
            val first = errors.optJSONObject(0)
            "${first?.optString("code", "") ?: ""} ${first?.optString("message", "Cloudflare error") ?: "Cloudflare error"}"
        } else "Cloudflare request failed"
        return if (code > 0) "HTTP $code: $details" else details
    }

    private fun writeText(out: OutputStream, value: String) {
        out.write(value.toByteArray(Charsets.UTF_8))
    }

    private fun runTask(startMessage: String, task: () -> Unit) {
        showStatus(startMessage)
        Thread {
            try {
                task()
            } catch (e: Exception) {
                val message = e.message ?: e.javaClass.simpleName
                runOnUiThread { showStatus("FAILED\n$message") }
            }
        }.start()
    }

    private fun showStatus(message: String) {
        runOnUiThread {
            statusView.text = "Status:\n$message"
        }
    }

    private fun formatBytes(size: Long): String =
        if (size < 1024) "$size B" else String.format("%.1f KB", size / 1024.0)
}
