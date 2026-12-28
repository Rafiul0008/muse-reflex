package com.muse.reflex;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** v8 General: auto-start the server on boot (toggle in MainActivity,
 *  default on). Accessibility still needs to be enabled by the user;
 *  shell/files/clipboard/health/MCP work without it. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        String action = intent == null ? "" : intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)
                && !"com.htc.intent.action.QUICKBOOT_POWERON".equals(action))
            return;
        if (!ServerService.prefBool(ctx, "auto_start", true)) return;
        ServerService.deviceToken(ctx); // ensure token exists
        try {
            ctx.startForegroundService(new Intent(ctx, ServerService.class));
        } catch (Throwable ignored) {
            // Some OEMs restrict FGS start from boot; opening the app
            // starts the server as before.
        }
    }
}
