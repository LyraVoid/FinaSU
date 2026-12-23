package me.weishu.kernelsu.ui.util

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.weishu.kernelsu.R
import me.weishu.kernelsu.ui.util.module.LatestVersionInfo
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * Downloads a manager release APK through [DownloadService] (progress in [DownloadManager]) and
 * installs it: as root via `pm install`, otherwise through a user-confirmed PackageInstaller
 * session. The APK is verified against the installed app before anything is installed.
 */
object ManagerUpdater {
    private val SUPPORTED_ABIS = setOf("arm64-v8a", "x86_64", "riscv64")

    /** Returns true when installed through root, false when submitted to the system installer. */
    suspend fun downloadAndInstall(
        context: Context,
        update: LatestVersionInfo,
        onProgress: (Int) -> Unit = {},
    ): Boolean = withContext(Dispatchers.IO) {
        if (!isManagerReleaseUrl(update.downloadUrl)) {
            throw IOException(context.getString(R.string.manager_update_bad_source))
        }
        val fileName = update.downloadUrl.substringAfterLast('/').ifBlank { "FinaSU-update.apk" }
        val uri = download(
            url = update.downloadUrl,
            fileName = fileName,
            onProgress = onProgress,
            completionAction = DownloadCompletionAction.OPEN_FILE,
        ) ?: throw IOException(context.getString(R.string.manager_update_download_failed))

        val apk = File.createTempFile("manager-update-", ".apk", context.cacheDir)
        try {
            copyUriToFile(context, uri, apk)
            verifyApk(context, apk, update.versionCode)
            if (RootShell.awaitReady() == RootShellStatus.Ready) {
                installAsRoot(context, apk)
                true
            } else {
                submitInstall(context, apk)
                false
            }
        } finally {
            apk.delete()
        }
    }

    private fun copyUriToFile(context: Context, uri: Uri, target: File) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException(context.getString(R.string.manager_update_invalid_apk))
        input.use { source -> target.outputStream().use { source.copyTo(it) } }
    }

    private fun verifyApk(context: Context, apk: File, expectedVersionCode: Int) {
        val pm = context.packageManager
        val candidate = pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw IOException(context.getString(R.string.manager_update_invalid_apk))
        val installed = runCatching {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }.getOrNull() ?: throw IOException(context.getString(R.string.manager_update_invalid_apk))
        if (candidate.packageName != context.packageName ||
            candidate.longVersionCode != expectedVersionCode.toLong() ||
            candidate.longVersionCode <= installed.longVersionCode ||
            !sameSignature(pm, context.packageName, candidate)
        ) {
            throw IOException(context.getString(R.string.manager_update_invalid_apk))
        }
        val abi = Build.SUPPORTED_ABIS.firstOrNull { it in SUPPORTED_ABIS }
            ?: throw IOException(context.getString(R.string.manager_update_unsupported_arch))
        if (!apkContainsAbi(apk, abi)) {
            throw IOException(context.getString(R.string.manager_update_unsupported_arch))
        }
    }

    private fun sameSignature(pm: PackageManager, packageName: String, candidate: PackageInfo): Boolean {
        val signers = candidate.signingInfo?.apkContentsSigners ?: return false
        return signers.isNotEmpty() && signers.all { signer ->
            pm.hasSigningCertificate(packageName, signer.toByteArray(), PackageManager.CERT_INPUT_RAW_X509)
        }
    }

    private fun apkContainsAbi(apk: File, abi: String): Boolean = ZipFile(apk).use { zip ->
        zip.entries().asSequence().any { entry ->
            val parts = entry.name.split('/')
            parts.size >= 3 && parts[0] == "lib" && parts[1] == abi
        }
    }

    private suspend fun installAsRoot(context: Context, apk: File) {
        val cmd = "cat ${apk.absolutePath.shellQuote()} | pm install -r -S ${apk.length()}"
        val result = awaitRootShell().newJob()
            .add(cmd)
            .to(ArrayList(), ArrayList())
            .exec()
        if (!result.isSuccess) {
            throw IOException((result.err + result.out).joinToString("\n").ifBlank {
                context.getString(R.string.manager_update_install_failed)
            })
        }
    }

    private fun submitInstall(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val sessionId = installer.createSession(
            PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(apk.length())
            }
        )
        var committed = false
        try {
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("manager.apk", 0, apk.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val callback = Intent(context, ManagerInstallReceiver::class.java)
                    .setAction(ManagerInstallReceiver.ACTION_INSTALL_RESULT)
                val pending = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callback,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(pending.intentSender)
                committed = true
            }
        } finally {
            if (!committed) installer.abandonSession(sessionId)
        }
    }

    private fun String.shellQuote(): String = "'" + replace("'", "'\\''") + "'"
}

class ManagerInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_RESULT) return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS ->
                Toast.makeText(context, R.string.manager_update_installed, Toast.LENGTH_LONG).show()

            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirmation?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let(context::startActivity)
            }

            else -> Toast.makeText(context, R.string.manager_update_install_failed, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "me.weishu.kernelsu.action.MANAGER_INSTALL_RESULT"
    }
}
