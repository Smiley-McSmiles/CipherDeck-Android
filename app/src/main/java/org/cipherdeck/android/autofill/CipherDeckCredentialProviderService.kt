package org.cipherdeck.android.autofill

import android.app.PendingIntent
import android.app.slice.Slice
import android.app.slice.SliceSpec
import android.content.Intent
import android.credentials.ClearCredentialStateException
import android.credentials.CreateCredentialException
import android.credentials.GetCredentialException
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import android.service.credentials.BeginCreateCredentialRequest
import android.service.credentials.BeginCreateCredentialResponse
import android.service.credentials.BeginGetCredentialRequest
import android.service.credentials.BeginGetCredentialResponse
import android.service.credentials.ClearCredentialStateRequest
import android.service.credentials.CreateEntry
import android.service.credentials.CredentialEntry
import android.service.credentials.CredentialProviderService
import androidx.annotation.RequiresApi
import org.cipherdeck.android.MainActivity
import org.cipherdeck.android.R
import org.cipherdeck.android.core.VaultSession

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class CipherDeckCredentialProviderService : CredentialProviderService() {

    override fun onBeginGetCredential(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    ) {
        val builder = BeginGetCredentialResponse.Builder()
        val rpId = request.callingAppInfo?.packageName.orEmpty()
        val pi = PendingIntent.getActivity(
            this,
            2001,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val icon = Icon.createWithResource(this, R.mipmap.ic_launcher)

        for (option in request.beginGetCredentialOptions) {
            if (option.type == "androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL") {
                for ((card, pk) in VaultSession.matchPasskeys(rpId)) {
                    val slice = buildCredentialSlice(
                        title = pk.userName.ifBlank { card.title.value },
                        subtitle = card.title.value.ifBlank { pk.rpId },
                        icon = icon,
                        pi = pi,
                    )
                    builder.addCredentialEntry(CredentialEntry(option, slice))
                }
            } else if (option.type == "android.credentials.TYPE_PASSWORD_CREDENTIAL") {
                for (card in VaultSession.matchLogins(rpId).take(5)) {
                    val slice = buildCredentialSlice(
                        title = card.username.value.ifBlank { card.email.value.ifBlank { card.title.value } },
                        subtitle = card.title.value,
                        icon = icon,
                        pi = pi,
                    )
                    builder.addCredentialEntry(CredentialEntry(option, slice))
                }
            }
        }
        callback.onResult(builder.build())
    }

    override fun onBeginCreateCredential(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    ) {
        val pi = PendingIntent.getActivity(
            this,
            2002,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val icon = Icon.createWithResource(this, R.mipmap.ic_launcher)
        val slice = buildCredentialSlice(
            title = "CipherDeck Vault",
            subtitle = "Save passkey / credential in CipherDeck",
            icon = icon,
            pi = pi,
        )
        val response = BeginCreateCredentialResponse.Builder()
            .addCreateEntry(CreateEntry(slice))
            .build()
        callback.onResult(response)
    }

    override fun onClearCredentialState(
        request: ClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialStateException>,
    ) {
        callback.onResult(null)
    }

    @Suppress("DEPRECATION")
    private fun buildCredentialSlice(
        title: String,
        subtitle: String,
        icon: Icon,
        pi: PendingIntent,
    ): Slice {
        val actionSlice = Slice.Builder(Uri.EMPTY, SliceSpec("CredentialEntry", 1))
            .addText(title, null, listOf("android.credentials.ui.slice.hint.TITLE"))
            .addText(subtitle, null, listOf("android.credentials.ui.slice.hint.SUBTITLE"))
            .addIcon(icon, null, listOf("android.credentials.ui.slice.hint.ICON"))
            .build()
        return Slice.Builder(Uri.EMPTY, SliceSpec("CredentialEntry", 1))
            .addAction(pi, actionSlice, "android.credentials.ui.slice.hint.PENDING_INTENT")
            .build()
    }
}
