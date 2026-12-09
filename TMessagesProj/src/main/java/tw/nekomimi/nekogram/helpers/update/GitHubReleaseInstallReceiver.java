package tw.nekomimi.nekogram.helpers.update;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Receives {@link android.content.pm.PackageInstaller} session status for {@link GitHubReleaseUpdater}.
 */
public class GitHubReleaseInstallReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!GitHubReleaseUpdater.ACTION_INSTALL_STATUS.equals(intent.getAction()) || !GitHubReleaseUpdater.isEnabled()) {
            return;
        }
        GitHubReleaseUpdater.getInstance().onInstallStatus(context, intent);
    }
}
