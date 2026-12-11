package com.shashika.securevideo

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File

class DownloadsActivity : AppCompatActivity() {

    private var data: List<DlItem> = emptyList()
    private lateinit var empty: TextView
    private val adapter = Adapter()
    private val h = Handler(Looper.getMainLooper())
    private val dm by lazy { getSystemService(DOWNLOAD_SERVICE) as DownloadManager }
    private val tick = object : Runnable {
        override fun run() { refresh(); h.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_downloads)
        DownloadStore.init(this)
        empty = findViewById(R.id.dlEmpty)
        findViewById<ListView>(R.id.dlList).adapter = adapter
        findViewById<View>(R.id.dlBack).setOnClickListener { finish() }
        findViewById<View>(R.id.dlClear).setOnClickListener {
            DownloadStore.removeFinished(); refresh()
            Toast.makeText(this, "List cleared (files are kept)", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }

    private fun refresh() {
        var changed = false
        DownloadStore.snapshot().filter { !it.isHls && (it.status == DownloadStore.RUNNING || it.status == DownloadStore.PAUSED) }
            .forEach { d ->
                dm.query(DownloadManager.Query().setFilterById(d.dmId))?.use { c ->
                    if (c.moveToFirst()) {
                        val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        d.done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        d.total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        val old = d.status
                        d.status = when (st) {
                            DownloadManager.STATUS_SUCCESSFUL -> DownloadStore.DONE
                            DownloadManager.STATUS_FAILED -> { d.msg = "Download failed"; DownloadStore.FAILED }
                            DownloadManager.STATUS_PAUSED -> DownloadStore.PAUSED
                            else -> DownloadStore.RUNNING
                        }
                        if (old != d.status) changed = true
                    } else { d.status = DownloadStore.FAILED; d.msg = "Removed"; changed = true }
                }
            }
        if (changed) DownloadStore.save()
        data = DownloadStore.snapshot().reversed()
        empty.visibility = if (data.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun uriFor(d: DlItem): Uri? =
        if (!d.isHls) dm.getUriForDownloadedFile(d.dmId)
        else d.path?.let { FileProvider.getUriForFile(this, "$packageName.files", File(it)) }

    private fun open(d: DlItem) {
        val u = uriFor(d) ?: return Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show()
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "No video player found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun share(d: DlItem) {
        val u = uriFor(d) ?: return Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show()
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("video/*").putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share video"))
    }

    private fun delete(d: DlItem) {
        AlertDialog.Builder(this).setMessage("Delete ${d.name} and its file?")
            .setPositiveButton("Delete") { _, _ ->
                if (!d.isHls) dm.remove(d.dmId) else d.path?.let { File(it).delete() }
                DownloadStore.remove(d); refresh()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun fmt(b: Long) = Formatter.formatShortFileSize(this, b)

    inner class Adapter : BaseAdapter() {
        override fun getCount() = data.size
        override fun getItem(p: Int) = data[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, v: View?, parent: ViewGroup): View {
            val row = v ?: LayoutInflater.from(this@DownloadsActivity).inflate(R.layout.item_download, parent, false)
            val d = data[p]
            val bar = row.findViewById<ProgressBar>(R.id.dBar)
            val info = row.findViewById<TextView>(R.id.dInfo)
            val open = row.findViewById<View>(R.id.dOpen)
            val share = row.findViewById<View>(R.id.dShare)
            row.findViewById<TextView>(R.id.dName).text = d.name
            val pct = if (d.total > 0) (d.done * 100 / d.total).toInt() else 0
            when (d.status) {
                DownloadStore.DONE -> {
                    bar.visibility = View.GONE
                    val size = if (d.isHls) File(d.path ?: "").length() else d.total
                    info.text = "✓ Completed · ${fmt(size)}"
                }
                DownloadStore.FAILED -> { bar.visibility = View.GONE; info.text = "✗ " + d.msg.ifBlank { "Failed" } }
                else -> {
                    bar.visibility = View.VISIBLE
                    bar.isIndeterminate = d.total <= 0
                    bar.progress = pct
                    info.text = when {
                        d.status == DownloadStore.PAUSED -> "Waiting for network…"
                        d.isHls -> "Stream · segment ${d.done}/${d.total}"
                        d.total > 0 -> "$pct% · ${fmt(d.done)} / ${fmt(d.total)}"
                        else -> "Starting…"
                    }
                }
            }
            val done = d.status == DownloadStore.DONE
            open.visibility = if (done) View.VISIBLE else View.GONE
            share.visibility = if (done) View.VISIBLE else View.GONE
            open.setOnClickListener { open(d) }
            share.setOnClickListener { share(d) }
            row.findViewById<View>(R.id.dDelete).setOnClickListener { delete(d) }
            return row
        }
    }
}
