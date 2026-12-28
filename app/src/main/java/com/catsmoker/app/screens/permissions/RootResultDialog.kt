package com.catsmoker.app.screens.permissions

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import com.catsmoker.app.R
import com.catsmoker.app.platform.shell.RootManager
import com.catsmoker.app.platform.shell.RootRequestResult
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.BlurredAlertDialog

/**
 * Why a root request did not produce a shell, in the manager's own terms.
 *
 * One sentence used to cover every outcome ("Root was not granted. Check the prompt or your root
 * manager"), which left the user unable to tell an uninstalled `su` from a Magisk **Deny** rule, a
 * hidden prompt, or CatSmoker's own shell failing. Every branch here names the failing side, says
 * what to check, and offers the two actions that can actually help: open the manager app, or retry.
 */
@Composable
internal fun RootResultDialog(
    result: RootRequestResult,
    onDismiss: () -> Unit,
    onRetry: () -> Unit
) {
    val context = LocalContext.current
    val manager: RootManager? = when (result) {
        is RootRequestResult.DeniedByManager -> result.manager
        is RootRequestResult.TimedOut -> result.manager
        is RootRequestResult.ManagerInstalledNoSu -> result.manager
        is RootRequestResult.ShellError -> result.manager
        is RootRequestResult.NotRootUid -> null
        is RootRequestResult.Granted -> result.manager
        RootRequestResult.NoBinary -> null
    }
    var detailsOpen by remember(result) { mutableStateOf(false) }
    val body = rootFailureMessage(result)

    BlurredAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.core_root_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (manager?.launchable == true) {
                    CatsmokerButton(
                        onClick = {
                            val intent = context.packageManager
                                .getLaunchIntentForPackage(manager.packageName)
                            if (intent != null) {
                                try {
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                    Toast.makeText(
                                        context,
                                        R.string.onb_settings_unavailable,
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.core_root_open_manager, manager.label))
                    }
                }

                TextButton(onClick = { detailsOpen = !detailsOpen }) {
                    Text(stringResource(R.string.core_root_details), fontSize = 12.sp)
                }
                if (detailsOpen) {
                    val details = rootResultDetails(result, manager, context)
                    SelectionContainer {
                        Text(
                            text = details,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                .padding(8.dp)
                        )
                    }
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("root", details))
                        Toast.makeText(context, R.string.core_root_details_copied, Toast.LENGTH_SHORT).show()
                    }) {
                        Text(stringResource(R.string.core_root_copy_details), fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.core_root_retry), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.core_root_close)) }
        }
    )
}

/** The sentence that names which side failed and what to do about it. */
@Composable
private fun rootFailureMessage(result: RootRequestResult): String = when (result) {
    is RootRequestResult.Granted -> stringResource(R.string.onb_perm_granted)
    RootRequestResult.NoBinary -> stringResource(R.string.core_root_fail_no_binary)
    is RootRequestResult.ManagerInstalledNoSu ->
        stringResource(R.string.core_root_fail_manager_no_su, result.manager.label)
    is RootRequestResult.DeniedByManager -> result.manager?.let { manager ->
        stringResource(R.string.core_root_fail_denied, manager.label)
    } ?: stringResource(R.string.core_root_fail_denied_generic)
    is RootRequestResult.TimedOut ->
        stringResource(R.string.core_root_fail_timeout, result.timeoutSeconds.toInt())
    is RootRequestResult.NotRootUid ->
        stringResource(R.string.core_root_fail_not_root_uid, result.actualOutput.ifBlank { "?" })
    is RootRequestResult.ShellError ->
        stringResource(R.string.core_root_fail_shell_error, result.message ?: result.exceptionName)
}

/** One compact, copyable line with the measured facts behind the verdict. */
internal fun rootResultDetails(
    result: RootRequestResult,
    manager: RootManager?,
    context: Context
): String {
    val binary = when (result) {
        is RootRequestResult.Granted -> result.binaryPath
        is RootRequestResult.DeniedByManager -> result.binaryPath
        is RootRequestResult.TimedOut -> result.binaryPath
        is RootRequestResult.NotRootUid -> result.binaryPath
        is RootRequestResult.ShellError -> result.binaryPath
        is RootRequestResult.ManagerInstalledNoSu -> null
        RootRequestResult.NoBinary -> null
    } ?: "su"
    val exit = when (result) {
        is RootRequestResult.DeniedByManager -> result.exitCode?.toString() ?: "-"
        is RootRequestResult.NotRootUid -> "0"
        else -> "-"
    }
    val elapsed = when (result) {
        is RootRequestResult.DeniedByManager -> result.elapsedMs
        else -> 0L
    }
    val stderr = when (result) {
        is RootRequestResult.DeniedByManager -> result.stderr ?: ""
        is RootRequestResult.NotRootUid -> result.actualOutput
        is RootRequestResult.ShellError -> result.message ?: result.exceptionName
        else -> ""
    }.ifBlank { "-" }
    return context.getString(
        R.string.core_root_details_format,
        binary,
        exit,
        elapsed,
        manager?.let { "${it.packageName} (${it.label})" } ?: "-",
        stderr
    )
}
