package app.openmusic

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Library header entry for «Informazioni / Privacy». */
@Composable
internal fun AboutButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Rounded.Info, contentDescription = stringResource(R.string.about_title))
    }
}

/** «Informazioni / Privacy»: app version and the privacy policy, opened in the browser. */
@Composable
internal fun AboutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val version = remember(context) { appVersion(context) }
    var noBrowser by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.about_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.about_app_name),
                    style = MaterialTheme.typography.titleMedium)
                Text(version, style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.about_summary),
                    style = MaterialTheme.typography.bodyMedium)
                if (noBrowser) Text(
                    stringResource(R.string.about_no_browser, AboutLinks.PRIVACY_POLICY_URL),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { noBrowser = !openPrivacyPolicy(context) }) {
                Text(stringResource(R.string.about_privacy_policy))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.about_close)) }
        },
    )
}

/** Hands the URL to the browser: Open Music itself makes no network request. */
private fun openPrivacyPolicy(context: Context): Boolean = try {
    context.startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse(AboutLinks.PRIVACY_POLICY_URL))
            .addCategory(Intent.CATEGORY_BROWSABLE)
    )
    true
} catch (_: ActivityNotFoundException) {
    false
}

private fun appVersion(context: Context): String {
    val manager = context.packageManager
    val info = if (Build.VERSION.SDK_INT >= 33) {
        manager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION") manager.getPackageInfo(context.packageName, 0)
    }
    val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
    else @Suppress("DEPRECATION") info.versionCode.toLong()
    return context.getString(R.string.about_version, info.versionName.orEmpty(), code)
}
