package com.rapidnotify.app

import android.content.ClipboardManager
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Collapsible sections of Bible verses. Starred verses sort to the top of their section. */
class VersesActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_verses)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        val tb = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(tb)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        tb.setNavigationOnClickListener { finish() }
        container = findViewById(R.id.sections)
        findViewById<View>(R.id.add_section).setOnClickListener { newSection() }
    }

    override fun onResume() {
        super.onResume()
        if (PinLock.isLocked(this)) { finish(); return }
        render()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "New section").setIcon(R.drawable.ic_add)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == 1) { newSection(); return true }
        return super.onOptionsItemSelected(item)
    }

    private fun render() {
        container.removeAllViews()
        VerseStore.sections(this).forEach { container.addView(sectionView(it)) }
    }

    private fun sectionView(s: VerseSection): View {
        val v = layoutInflater.inflate(R.layout.item_verse_section, container, false)
        val body = v.findViewById<LinearLayout>(R.id.body)
        val chevron = v.findViewById<ImageView>(R.id.chevron)
        val expanded = VerseStore.isExpanded(this, s.id)
        val starred = s.verses.count { it.starred }

        v.findViewById<TextView>(R.id.title).text = s.name
        v.findViewById<TextView>(R.id.subtitle).text = buildString {
            append(if (s.verses.size == 1) "1 verse" else "${s.verses.size} verses")
            if (starred > 0) append(" · $starred ★")
        }
        body.visibility = if (expanded) View.VISIBLE else View.GONE
        chevron.rotation = if (expanded) 180f else 0f
        v.findViewById<View>(R.id.header).setOnClickListener {
            val now = body.visibility != View.VISIBLE
            VerseStore.setExpanded(this, s.id, now)
            body.visibility = if (now) View.VISIBLE else View.GONE
            chevron.animate().rotation(if (now) 180f else 0f).setDuration(150).start()
        }
        v.findViewById<View>(R.id.more).apply {
            visibility = if (s.builtIn) View.GONE else View.VISIBLE
            setOnClickListener { sectionMenu(s) }
        }

        val empty = v.findViewById<TextView>(R.id.empty)
        if (s.verses.isEmpty()) {
            empty.visibility = View.VISIBLE
            empty.text = if (s.builtIn)
                "Verses for this section are coming in a future update. In the meantime you can paste in your own."
            else "No verses yet. Tap “Add verse” to paste one in."
        } else empty.visibility = View.GONE

        val list = v.findViewById<LinearLayout>(R.id.verses)
        s.sorted.forEach { verse -> list.addView(verseView(s, verse, list)) }
        v.findViewById<MaterialButton>(R.id.add_verse).setOnClickListener { editVerse(s, null) }
        return v
    }

    private fun verseView(s: VerseSection, verse: Verse, parent: LinearLayout): View {
        val v = layoutInflater.inflate(R.layout.item_verse, parent, false)
        v.findViewById<TextView>(R.id.text).text = verse.text
        v.findViewById<TextView>(R.id.reference).apply {
            text = verse.reference
            visibility = if (verse.reference.isEmpty()) View.GONE else View.VISIBLE
        }
        v.findViewById<ImageView>(R.id.star).apply {
            setImageResource(if (verse.starred) R.drawable.ic_star else R.drawable.ic_star_border)
            contentDescription = if (verse.starred) "Unstar verse" else "Star verse"
            setOnClickListener { VerseStore.toggleStar(this@VersesActivity, s.id, verse.id); render() }
        }
        v.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setItems(arrayOf("Edit verse", "Delete verse")) { _, which ->
                    if (which == 0) editVerse(s, verse)
                    else MaterialAlertDialogBuilder(this)
                        .setTitle("Delete this verse?")
                        .setPositiveButton("Delete") { _, _ -> VerseStore.deleteVerse(this, s.id, verse.id); render() }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                .show()
        }
        return v
    }

    private fun editVerse(s: VerseSection, existing: Verse?) {
        val form = layoutInflater.inflate(R.layout.dialog_verse, null)
        val text = form.findViewById<EditText>(R.id.verse_text)
        val ref = form.findViewById<EditText>(R.id.verse_ref)
        existing?.let { text.setText(it.text); ref.setText(it.reference) }
        val d = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "Add verse to ${s.name}" else "Edit verse")
            .setView(form)
            .setPositiveButton("Save", null)
            .setNeutralButton("Paste", null)
            .setNegativeButton("Cancel", null)
            .show()
        d.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val clip = getSystemService(ClipboardManager::class.java).primaryClip
            val pasted = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
            if (pasted.isNullOrBlank()) toast("Clipboard is empty") else text.setText(pasted.trim())
        }
        d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val t = text.text.toString().trim()
            if (t.isEmpty()) { text.error = "Paste or type a verse"; return@setOnClickListener }
            if (existing == null) {
                VerseStore.addVerse(this, s.id, t, ref.text.toString())
                VerseStore.setExpanded(this, s.id, true)
            } else {
                VerseStore.editVerse(this, s.id, existing.id, t, ref.text.toString())
            }
            d.dismiss()
            render()
        }
    }

    private fun newSection() = askName("New section", "") { name ->
        val s = VerseStore.addSection(this, name)
        VerseStore.setExpanded(this, s.id, true)
        render()
    }

    private fun sectionMenu(s: VerseSection) {
        MaterialAlertDialogBuilder(this)
            .setTitle(s.name)
            .setItems(arrayOf("Rename section", "Delete section")) { _, which ->
                if (which == 0) askName("Rename section", s.name) { VerseStore.renameSection(this, s.id, it); render() }
                else MaterialAlertDialogBuilder(this)
                    .setTitle("Delete “${s.name}”?")
                    .setMessage(if (s.verses.isEmpty()) null else "Its ${s.verses.size} verse(s) will be deleted too.")
                    .setPositiveButton("Delete") { _, _ -> VerseStore.deleteSection(this, s.id); render() }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .show()
    }

    private fun askName(title: String, initial: String, onOk: (String) -> Unit) {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(initial); setSelection(initial.length); hint = "Section name"
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(et) }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val n = et.text.toString().trim()
                if (n.isNotEmpty()) onOk(n)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
