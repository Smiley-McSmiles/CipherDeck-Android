package org.cipherdeck.android.autofill

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import org.cipherdeck.android.MainActivity
import org.cipherdeck.android.core.VaultSession

class CipherDeckAutofillService : AutofillService() {

    private data class ParsedFields(
        var usernameId: AutofillId? = null,
        var passwordId: AutofillId? = null,
        var domain: String? = null,
        var packageName: String? = null,
    )

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback,
    ) {
        val structure = request.fillContexts.lastOrNull()?.structure
        if (structure == null) {
            callback.onSuccess(null)
            return
        }

        val parsed = ParsedFields(packageName = structure.activityComponent?.packageName)
        for (i in 0 until structure.windowNodeCount) {
            traverseNode(structure.getWindowNodeAt(i).rootViewNode, parsed)
        }

        val userId = parsed.usernameId
        val passId = parsed.passwordId
        if (userId == null && passId == null) {
            callback.onSuccess(null)
            return
        }

        val responseBuilder = FillResponse.Builder()
        val vault = VaultSession.vault
        if (vault == null) {
            val unlockIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val pi = PendingIntent.getActivity(
                this,
                1001,
                unlockIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                setTextViewText(android.R.id.text1, "Unlock CipherDeck to autofill")
            }
            val authIds = listOfNotNull(userId, passId).toTypedArray()
            responseBuilder.setAuthentication(authIds, pi.intentSender, presentation)
            callback.onSuccess(responseBuilder.build())
            return
        }

        val query = parsed.domain?.takeIf { it.isNotBlank() } ?: parsed.packageName
        val matches = VaultSession.matchLogins(query)
        for (card in matches.take(8)) {
            val label = buildString {
                append(card.title.value.ifBlank { "Login" })
                val u = card.username.value.ifBlank { card.email.value }
                if (u.isNotBlank()) append(" ($u)")
            }
            val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                setTextViewText(android.R.id.text1, label)
            }
            val ds = Dataset.Builder(presentation)
            var hasValue = false
            val userText = card.username.value.ifBlank { card.email.value }
            if (userId != null && userText.isNotEmpty()) {
                ds.setValue(userId, AutofillValue.forText(userText))
                hasValue = true
            }
            if (passId != null && card.password.value.isNotEmpty()) {
                ds.setValue(passId, AutofillValue.forText(card.password.value))
                hasValue = true
            }
            if (hasValue) {
                responseBuilder.addDataset(ds.build())
            }
        }

        val saveIds = listOfNotNull(userId, passId).toTypedArray()
        if (saveIds.isNotEmpty()) {
            val saveType = if (passId != null) SaveInfo.SAVE_DATA_TYPE_PASSWORD else SaveInfo.SAVE_DATA_TYPE_USERNAME
            responseBuilder.setSaveInfo(SaveInfo.Builder(saveType, saveIds).build())
        }

        callback.onSuccess(responseBuilder.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }

    private fun traverseNode(node: AssistStructure.ViewNode?, parsed: ParsedFields) {
        if (node == null) return
        if (!node.webDomain.isNullOrBlank() && parsed.domain == null) {
            parsed.domain = node.webDomain
        }
        val autofillId = node.autofillId
        val hints = node.autofillHints?.map { it.lowercase() }.orEmpty()
        val inputType = node.inputType
        val isPasswordInput = (inputType and InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0 ||
            (inputType and InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) != 0 ||
            (inputType and InputType.TYPE_NUMBER_VARIATION_PASSWORD) != 0

        if (autofillId != null && node.autofillType != View.AUTOFILL_TYPE_NONE) {
            when {
                hints.any { it.contains("password") } || isPasswordInput -> {
                    if (parsed.passwordId == null) parsed.passwordId = autofillId
                }
                hints.any { it.contains("username") || it.contains("email") } ||
                    (node.hint?.contains("user", true) == true) ||
                    (node.hint?.contains("email", true) == true) -> {
                    if (parsed.usernameId == null) parsed.usernameId = autofillId
                }
            }
        }
        for (i in 0 until node.childCount) {
            traverseNode(node.getChildAt(i), parsed)
        }
    }
}
