package app.iptvplayer.tv.update

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Installiert über eine [PackageInstaller]-Sitzung, die Antworten bekommt [InstallReceiver]. */
class SystemInstaller(private val context: Context) : ApkInstaller {
    private val packages get() = context.packageManager

    override fun allowed(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packages.canRequestPackageInstalls()

    override fun openPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val page = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(page)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    override fun accepts(file: File): Boolean {
        val archive = packages.getPackageArchiveInfo(file.path, 0) ?: return false
        if (archive.packageName != context.packageName) return false
        val installed = packages.getPackageInfo(context.packageName, 0)
        return PackageInfoCompat.getLongVersionCode(archive) > PackageInfoCompat.getLongVersionCode(installed)
    }

    override suspend fun commit(file: File, onSession: (Int) -> Unit) {
        val installer = packages.packageInstaller
        val id = withContext(Dispatchers.IO) {
            // Sitzungen früherer Versuche, deren Frage nie beantwortet wurde.
            installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(context.packageName)
            params.setSize(file.length())
            val id = installer.createSession(params)
            try {
                installer.openSession(id).use { session ->
                    session.openWrite("app.apk", 0, file.length()).use { output ->
                        file.inputStream().use { it.copyTo(output) }
                        session.fsync(output)
                    }
                }
            } catch (e: Throwable) {
                runCatching { installer.abandonSession(id) }
                throw e
            }
            id
        }
        onSession(id)
        // Das System ergänzt den Intent um seine Antwort, ab Android 12 muss er dafür veränderlich sein.
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val answer = PendingIntent.getBroadcast(
            context,
            id,
            Intent(context, InstallReceiver::class.java).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or mutable,
        )
        installer.openSession(id).use { it.commit(answer.intentSender) }
    }
}
