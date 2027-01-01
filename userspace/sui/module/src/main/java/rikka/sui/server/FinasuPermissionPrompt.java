/*
 * This file is part of Sui.
 *
 * Sui is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Sui is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Sui.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (c) 2026 Sui Contributors
 */

package rikka.sui.server;

import android.content.ComponentName;
import android.content.Intent;
import rikka.sui.util.AppLaunchUtils;

/** Starts the FinaSU manager's transparent prompt activity over the requesting app. */
public final class FinasuPermissionPrompt {

    private static final String ACTIVITY_CLASS =
            "me.weishu.kernelsu.ui.screen.sui.SuiPermissionActivity";
    private static final String EXTRA_REQUEST_UID =
            "me.weishu.kernelsu.extra.sui_request_uid";
    private static final String EXTRA_REQUEST_PID =
            "me.weishu.kernelsu.extra.sui_request_pid";
    private static final String EXTRA_REQUEST_PACKAGE =
            "me.weishu.kernelsu.extra.sui_request_package";
    private static final String EXTRA_REQUEST_CODE =
            "me.weishu.kernelsu.extra.sui_request_code";

    private FinasuPermissionPrompt() {
    }

    public static boolean launch(
            String managerPackage,
            int requestUid,
            int requestPid,
            String packageName,
            int requestCode,
            int userId) {
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(managerPackage, ACTIVITY_CLASS));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra(EXTRA_REQUEST_UID, requestUid);
        intent.putExtra(EXTRA_REQUEST_PID, requestPid);
        intent.putExtra(EXTRA_REQUEST_PACKAGE, packageName);
        intent.putExtra(EXTRA_REQUEST_CODE, requestCode);
        return AppLaunchUtils.startActivityAsUser(intent, userId);
    }
}
