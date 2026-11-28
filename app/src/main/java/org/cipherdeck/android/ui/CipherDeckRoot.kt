package org.cipherdeck.android.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.cipherdeck.android.core.CardKind
import java.util.UUID

private sealed class SubPage {
    data class CardView(
        val cardId: UUID?,
        val kind: CardKind,
        val startInEdit: Boolean,
        val fromDraft: Boolean = false,
    ) : SubPage()
    data object Generator : SubPage()
    data object Merge : SubPage()
    data object Settings : SubPage()
}

@Composable
fun CipherDeckRoot(vm: VaultViewModel) {
    val openVault by vm.openVault.collectAsState()
    val draft by vm.draft.collectAsState()
    val embeddedSyncPrompt by vm.embeddedSyncPrompt.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var backgroundAt by remember { mutableLongStateOf(0L) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (vm.openVault.value != null) {
                        backgroundAt = SystemClock.elapsedRealtime()
                    }
                }
                Lifecycle.Event.ON_START -> {
                    val delaySec = vm.settings.int("security.auto_lock_seconds", 60)
                    if (backgroundAt > 0L && delaySec >= 0) {
                        val elapsed = SystemClock.elapsedRealtime() - backgroundAt
                        if (elapsed >= delaySec * 1000L) {
                            vm.lockVault()
                        }
                    }
                    backgroundAt = 0L
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var subPage by remember { mutableStateOf<SubPage?>(null) }
    var skipNextTransition by remember { mutableStateOf(false) }

    LaunchedEffect(openVault == null) {
        if (openVault == null) subPage = null
    }
    LaunchedEffect(subPage) {
        if (skipNextTransition) skipNextTransition = false
    }

    BackHandler(enabled = subPage != null) {
        subPage = null
    }

    val unlocked = openVault != null

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Unlocked vault list zooms in smoothly like Ward-Android
        AnimatedVisibility(
            visible = unlocked,
            enter = scaleIn(initialScale = 0.88f, animationSpec = tween(280, easing = FastOutSlowInEasing)) + fadeIn(tween(200)),
            exit = fadeOut(tween(150)),
            label = "vault_root",
        ) {
            val state = openVault
            if (state != null) {
                Box(Modifier.fillMaxSize()) {
                    VaultListScreen(
                        vm = vm,
                        state = state,
                        draft = draft,
                        onOpenCard = { id -> subPage = SubPage.CardView(id, CardKind.Login, false) },
                        onCreateCard = { kind -> subPage = SubPage.CardView(null, kind, true) },
                        onOpenDraft = { d -> subPage = SubPage.CardView(null, d.kind, true, fromDraft = true) },
                        onDiscardDraft = { vm.clearDraft() },
                        onOpenGenerator = { subPage = SubPage.Generator },
                        onOpenMerge = { subPage = SubPage.Merge },
                        onOpenSettings = { subPage = SubPage.Settings },
                    )

                    AnimatedContent(
                        targetState = subPage,
                        transitionSpec = {
                            if (skipNextTransition) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else if (targetState != null) {
                                (slideInHorizontally(tween(240)) { it } togetherWith
                                    slideOutHorizontally(tween(240)) { -it / 3 }).using(null)
                            } else {
                                (EnterTransition.None togetherWith
                                    slideOutHorizontally(tween(220)) { it }).using(null)
                            }
                        },
                        label = "subpage",
                    ) { page ->
                        when (page) {
                            is SubPage.CardView -> SwipeBack(
                                onBack = { skipNextTransition = true; subPage = null },
                            ) {
                                CardDetailScreen(
                                    vm = vm,
                                    state = state,
                                    cardId = page.cardId,
                                    initialKind = page.kind,
                                    startInEdit = page.startInEdit,
                                    isDraft = page.fromDraft,
                                    initialDraft = if (page.fromDraft) draft else null,
                                    onBack = { subPage = null },
                                    onNavigateToCardByTitle = { targetTitle ->
                                        val match = state.vault.activeCards().firstOrNull {
                                            it.title.value.equals(targetTitle, ignoreCase = true)
                                        }
                                        if (match != null) {
                                            subPage = SubPage.CardView(match.id, match.kind.value, false)
                                        }
                                    },
                                )
                            }
                            SubPage.Generator -> SwipeBack(
                                onBack = { skipNextTransition = true; subPage = null },
                            ) {
                                PasswordGenScreen(
                                    onBack = { subPage = null },
                                    clearClipboardSeconds = vm.settings.int("security.clipboard_clear_seconds", 30),
                                )
                            }
                            SubPage.Merge -> SwipeBack(
                                onBack = { skipNextTransition = true; subPage = null },
                            ) {
                                MergeScreen(
                                    vm = vm,
                                    currentState = state,
                                    onBack = { subPage = null },
                                )
                            }
                            SubPage.Settings -> SwipeBack(
                                onBack = { skipNextTransition = true; subPage = null },
                            ) {
                                SettingsScreen(
                                    vm = vm,
                                    state = state,
                                    onBack = { subPage = null },
                                )
                            }
                            null -> Unit
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = !unlocked,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(180)),
            label = "welcome_lock",
        ) {
            WelcomeScreen(vm)
        }

        embeddedSyncPrompt?.let { cfg ->
            AlertDialog(
                onDismissRequest = { vm.dismissEmbeddedSyncPrompt() },
                title = { Text("Embedded Sync Config Found") },
                text = {
                    val details = buildString {
                        append("This vault contains encrypted sync settings:\n")
                        if (cfg.serverUrl.isNotBlank()) append("• Server: ${cfg.serverUrl}\n")
                        if (cfg.vaultId.isNotBlank()) append("• Vault ID: ${cfg.vaultId}\n")
                        if (cfg.username.isNotBlank()) append("• Username: ${cfg.username}\n")
                        append("\nApply these sync settings to this device?")
                    }
                    Text(details)
                },
                confirmButton = {
                    Button(onClick = { vm.acceptEmbeddedSyncPrompt() }) {
                        Text("Apply")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { vm.dismissEmbeddedSyncPrompt() }) {
                        Text("Ignore")
                    }
                },
            )
        }
    }
}
