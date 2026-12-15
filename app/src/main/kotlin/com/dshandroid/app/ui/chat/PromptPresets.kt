package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * One reusable prompt snippet: [title] is the chip label, [body] is the text
 * inserted into the composer when the chip is tapped.
 *
 * Mirrors the desktop client's prompt presets (name/text, capped) under
 * Android naming: title/body.
 */
data class PromptPreset(
    val id: String,
    val title: String,
    val body: String,
)

/**
 * Persists [PromptPreset]s as a JSON array in SharedPreferences.
 *
 * Storage format: `[{"id":…, "title":…, "body":…}, …]` under one key, parsed
 * with kotlinx.serialization's tree API (the same approach as
 * `data/GatewayClient` / `data/Models`) — no `@Serializable` codegen and no
 * extra dependency. Decoding also accepts the desktop key names
 * (`name`/`text`) so a migrated store still loads.
 *
 * All methods are synchronous and never throw on malformed stored data
 * (corrupt JSON loads as an empty list; malformed / duplicate / blank /
 * over-limit entries are dropped). SharedPreferences access is disk-backed,
 * so callers must invoke [load] / [save] off the main thread — e.g. from
 * `LaunchedEffect { withContext(Dispatchers.IO) { store.load() } }`.
 * The composables in this file never touch the store.
 */
class PresetsStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Loads the stored presets, sanitized. Empty list when nothing/corrupt stored. */
    fun load(): List<PromptPreset> {
        val raw = try {
            prefs.getString(KEY_PRESETS, null)
        } catch (_: Exception) {
            null
        }
        if (raw.isNullOrBlank()) return emptyList()
        val array = try {
            Json.parseToJsonElement(raw) as? JsonArray
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        val seen = HashSet<String>()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.stringField("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (!seen.add(id)) return@mapNotNull null
            val title = (obj.stringField("title") ?: obj.stringField("name"))
                ?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val body = obj.stringField("body") ?: obj.stringField("text") ?: return@mapNotNull null
            if (body.length > MAX_BODY_LENGTH) return@mapNotNull null
            PromptPreset(id = id, title = title.take(MAX_TITLE_LENGTH), body = body)
        }.take(MAX_PRESETS)
    }

    /** Persists [presets] (sanitized: blank-id/title rows dropped, ids de-duplicated, caps applied). */
    fun save(presets: List<PromptPreset>) {
        val seen = HashSet<String>()
        val clean = presets.mapNotNull { preset ->
            val title = preset.title.trim()
            if (preset.id.isBlank() || title.isEmpty()) {
                null
            } else if (seen.add(preset.id)) {
                PromptPreset(
                    id = preset.id,
                    title = title.take(MAX_TITLE_LENGTH),
                    body = preset.body.take(MAX_BODY_LENGTH),
                )
            } else {
                null
            }
        }.take(MAX_PRESETS)
        val json = buildJsonArray {
            for (preset in clean) {
                add(buildJsonObject {
                    put("id", preset.id)
                    put("title", preset.title)
                    put("body", preset.body)
                })
            }
        }.toString()
        prefs.edit().putString(KEY_PRESETS, json).apply()
    }

    /**
     * Adds [preset]; when a preset with the same id already exists it is
     * replaced in place. Returns the persisted list. Adding a *new* id is
     * ignored once [MAX_PRESETS] is reached.
     */
    fun add(preset: PromptPreset): List<PromptPreset> {
        val current = load()
        val updated = if (current.any { it.id == preset.id }) {
            current.map { if (it.id == preset.id) preset else it }
        } else if (current.size >= MAX_PRESETS) {
            current
        } else {
            current + preset
        }
        save(updated)
        return load()
    }

    /** Replaces the preset with the same id; appends when absent. Returns the persisted list. */
    fun update(preset: PromptPreset): List<PromptPreset> {
        val current = load()
        val updated = if (current.any { it.id == preset.id }) {
            current.map { if (it.id == preset.id) preset else it }
        } else if (current.size >= MAX_PRESETS) {
            current
        } else {
            current + preset
        }
        save(updated)
        return load()
    }

    /** Removes the preset with [id] (no-op when absent). Returns the persisted list. */
    fun delete(id: String): List<PromptPreset> {
        val updated = load().filterNot { it.id == id }
        save(updated)
        return updated
    }

    /** Removes [preset] by id. Returns the persisted list. */
    fun delete(preset: PromptPreset): List<PromptPreset> = delete(preset.id)

    private fun JsonObject.stringField(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    companion object {
        /** Desktop-parity caps (see the web client's preset editor). */
        const val MAX_PRESETS = 20
        const val MAX_TITLE_LENGTH = 20
        const val MAX_BODY_LENGTH = 2000

        private const val PREFS_NAME = "dsh_prompt_presets"
        private const val KEY_PRESETS = "presets"
    }
}

/** A fresh preset id for a not-yet-saved preset. */
fun newPresetId(): String = UUID.randomUUID().toString()

/**
 * Horizontally scrolling row of preset chips above the composer.
 *
 * Tapping a chip reports the preset's [PromptPreset.body] via [onPick]
 * (the caller inserts it into the composer). The trailing "Manage" chip
 * invokes [onManage] and is always shown — even with no presets — so a
 * first preset can be created from here. Renders nothing but the manage
 * chip when [presets] is empty; blank-titled presets are skipped.
 */
@Composable
fun PresetChips(
    presets: List<PromptPreset>,
    onPick: (String) -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val managePresetsDesc = stringResource(R.string.i18n_manage_prompt_presets)
    val visible = remember(presets) { presets.filter { it.title.isNotBlank() } }
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(visible, key = { it.id }) { preset ->
            val insertPresetDesc = stringResource(R.string.i18n_insert_preset_arg, preset.title.trim())
            AssistChip(
                onClick = { onPick(preset.body) },
                label = { Text(preset.title.trim(), maxLines = 1) },
                modifier = Modifier.semantics { contentDescription = insertPresetDesc },
            )
        }
        item(key = "__manage__") {
            AssistChip(
                onClick = onManage,
                label = { Text(stringResource(R.string.i18n_manage), maxLines = 1) },
                colors = AssistChipDefaults.assistChipColors(
                    labelColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier.semantics { contentDescription = managePresetsDesc },
            )
        }
    }
}

/**
 * Create/edit dialog for one preset.
 *
 * [existing] == null creates a new preset (a fresh id is generated on save);
 * otherwise fields start from [existing] and the id is preserved. Save is
 * enabled only when the title is non-blank and both fields fit the store
 * caps, and reports the trimmed title with the body verbatim. When editing,
 * a destructive "Delete" action reports [existing] via [onDelete] — the
 * caller owns confirmation and persistence.
 */
@Composable
fun PresetEditorDialog(
    existing: PromptPreset?,
    onSave: (PromptPreset) -> Unit,
    onDelete: (PromptPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(existing?.id) { mutableStateOf(existing?.title.orEmpty()) }
    var body by remember(existing?.id) { mutableStateOf(existing?.body.orEmpty()) }
    val titleTooLong = title.length > PresetsStore.MAX_TITLE_LENGTH
    val bodyTooLong = body.length > PresetsStore.MAX_BODY_LENGTH
    val canSave = title.isNotBlank() && body.isNotBlank() && !titleTooLong && !bodyTooLong

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) stringResource(R.string.i18n_new_preset) else stringResource(R.string.i18n_edit_preset)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.i18n_title)) },
                    singleLine = true,
                    isError = titleTooLong,
                    supportingText = {
                        Text(
                            text = if (titleTooLong) {
                                stringResource(R.string.i18n_title_too_long, title.length, PresetsStore.MAX_TITLE_LENGTH)
                            } else {
                                "${title.length}/${PresetsStore.MAX_TITLE_LENGTH}"
                            },
                            color = if (titleTooLong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text(stringResource(R.string.i18n_prompt_text)) },
                    isError = bodyTooLong,
                    supportingText = {
                        Text(
                            text = if (bodyTooLong) {
                                stringResource(R.string.i18n_text_too_long, body.length, PresetsStore.MAX_BODY_LENGTH)
                            } else {
                                "${body.length}/${PresetsStore.MAX_BODY_LENGTH}"
                            },
                            color = if (bodyTooLong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp),
                    minLines = 3,
                    maxLines = 6,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        PromptPreset(
                            id = existing?.id?.takeIf { it.isNotBlank() } ?: newPresetId(),
                            title = title.trim(),
                            body = body,
                        ),
                    )
                },
                enabled = canSave,
            ) { Text(stringResource(R.string.models_save_btn)) }
        },
        dismissButton = {
            Row {
                if (existing != null) {
                    TextButton(onClick = { onDelete(existing) }) {
                        Text(stringResource(R.string.i18n_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
            }
        },
    )
}
