package app.iptvplayer.tv.update

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import app.iptvplayer.tv.IptvApplication

/** Antworten des Systems zur Installation. Nicht exportiert, nur unser eigener PendingIntent erreicht ihn. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updates = (context.applicationContext as IptvApplication).services.updates
        val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
            updates.finished(session, notice(status))
            return
        }
        val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
        if (question == null) {
            updates.finished(session, UpdateNotice.Failed)
            return
        }
        try {
            context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            updates.confirming(session)
        } catch (_: ActivityNotFoundException) {
            updates.finished(session, UpdateNotice.Failed)
        } catch (_: SecurityException) {
            updates.finished(session, UpdateNotice.Failed)
        }
    }

    private fun notice(status: Int) = when (status) {
        PackageInstaller.STATUS_SUCCESS -> null
        PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateNotice.Aborted
        PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateNotice.Blocked
        PackageInstaller.STATUS_FAILURE_CONFLICT -> UpdateNotice.Signature
        PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateNotice.NoSpace
        PackageInstaller.STATUS_FAILURE_INVALID -> UpdateNotice.Damaged
        else -> UpdateNotice.Failed
    }
}
