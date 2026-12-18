package com.racso.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

/**
 * Honest ThreeRT boundary notice and desktop handoff helper.
 * Never fakes ray tracing on HTML/DOM; inspects ThreeRT projects (game.ts) and hands off to macOS.
 */
final class ThreeRtHandoff {

    interface ActionHost {
        void pickFolderForThreeRtCheck();
        void showToast(String msg);
    }

    private ThreeRtHandoff() {
    }

    static void showDialog(final Activity activity, final VirtualHostBridge host, final ActionHost actionHost) {
        final boolean hasLocalTree = host.getMode() == VirtualHostBridge.Mode.SAF_TREE && host.getTreeUri() != null;
        final boolean activeIsThreeRt = hasLocalTree && host.folderContainsFile(host.getTreeUri(), "game.ts");
        final String folderName = hasLocalTree ? host.queryTreeDisplayName(host.getTreeUri()) : null;

        StringBuilder msg = new StringBuilder();
        msg.append("• 普通网页与本地 HTML/CSS DOM 在 Android 上原样呈现，不会叠加任何假光追滤镜或伪路径追踪着色器。\n\n");
        msg.append("• 真实硬件路径追踪需要包含几何、材质与灯光的 ThreeRT 3D 项目（含 game.ts），并运行在安装 ThreeRT 0.5.3 CLI 的 Apple Silicon Mac 上。\n\n");
        if (activeIsThreeRt) {
            msg.append("• 已检测到当前目录「").append(folderName).append("」包含 game.ts，可交接至 macOS 桌面端进行硬件光追试映。\n");
        } else if (hasLocalTree) {
            msg.append("• 当前目录「").append(folderName).append("」未发现 game.ts，属于普通 HTML 作品。\n");
        } else {
            msg.append("• 你也可以选择本地目录检查是否含 game.ts，或将桌面端启动命令分享/复制到 Mac 继续渲染。");
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle("光追 (ThreeRT) · 桌面交接")
                .setMessage(msg.toString())
                .setNegativeButton("知道了", null)
                .setNeutralButton("检查项目目录…", (dialog, which) -> actionHost.pickFolderForThreeRtCheck());

        if (activeIsThreeRt) {
            builder.setPositiveButton("交接至 Mac", (dialog, which) -> shareDesktopHandoff(activity, folderName, host.getTreeUri(), actionHost));
        } else {
            builder.setPositiveButton("复制 Mac 命令", (dialog, which) -> copyDesktopCommand(activity, folderName != null ? folderName : "<project-dir>", actionHost));
        }

        builder.show();
    }

    static void handlePickedFolder(final Activity activity, VirtualHostBridge host, final Uri treeUri, final ActionHost actionHost) {
        if (treeUri == null) {
            return;
        }
        final String name = host.queryTreeDisplayName(treeUri);
        boolean hasGameTs = host.folderContainsFile(treeUri, "game.ts");
        if (!hasGameTs) {
            new AlertDialog.Builder(activity)
                    .setTitle("未检测到 ThreeRT 项目")
                    .setMessage("目录「" + name + "」中未找到 game.ts。\n\n普通 HTML/DOM 页面没有 3D 场景数据，无法凭空光追；请选择包含 game.ts 的 ThreeRT 项目目录。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }

        new AlertDialog.Builder(activity)
                .setTitle("已识别 ThreeRT 项目：" + name)
                .setMessage("检测到 game.ts。Android 端不内置假光追；可将项目交接清单分享至 Mac，在 Apple Silicon Mac 上用 Racso Player + ThreeRT 0.5.3 执行硬件光追渲染。")
                .setPositiveButton("分享交接至 Mac", (dialog, which) -> shareDesktopHandoff(activity, name, treeUri, actionHost))
                .setNeutralButton("复制 CLI 命令", (dialog, which) -> copyDesktopCommand(activity, name, actionHost))
                .setNegativeButton("取消", null)
                .show();
    }

    private static String buildHandoffText(String projectName, Uri treeUri) {
        String safeName = (projectName == null || projectName.trim().isEmpty()) ? "my-threert-project" : projectName.trim();
        StringBuilder sb = new StringBuilder();
        sb.append("Racso Player · ThreeRT 桌面硬件光追交接\n");
        sb.append("项目名称：").append(safeName).append("\n");
        if (treeUri != null) {
            sb.append("Android SAF 来源：").append(treeUri.toString()).append("\n");
        }
        sb.append("\n在 Apple Silicon Mac 上安装 ThreeRT 0.5.3 与 Racso Player 后执行：\n");
        sb.append("1. 将项目目录「").append(safeName).append("」（含 game.ts）同步到 Mac\n");
        sb.append("2. 在 Racso Player 菜单选择：光追 (ThreeRT) → 渲染项目光追图…\n");
        sb.append("或终端执行：\n");
        sb.append("threert open \"/path/to/").append(safeName).append("\" && threert rt on && threert shot -o render.png --history 32\n");
        return sb.toString();
    }

    private static void copyDesktopCommand(Activity activity, String projectName, ActionHost actionHost) {
        String cmd = "threert open \"/path/to/" + projectName + "\" && threert rt on && threert shot -o render.png --history 32";
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("ThreeRT Desktop Command", cmd));
        }
        if (actionHost != null) {
            actionHost.showToast("已复制 ThreeRT 桌面端 CLI 命令");
        } else {
            Toast.makeText(activity, "已复制 ThreeRT 桌面端 CLI 命令", Toast.LENGTH_SHORT).show();
        }
    }

    private static void shareDesktopHandoff(Activity activity, String projectName, Uri treeUri, ActionHost actionHost) {
        String text = buildHandoffText(projectName, treeUri);
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("ThreeRT Handoff", text));
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "Racso Player ThreeRT 桌面交接 · " + projectName);
        send.putExtra(Intent.EXTRA_TEXT, text);
        activity.startActivity(Intent.createChooser(send, "交接 ThreeRT 项目至 Mac"));
        if (actionHost != null) {
            actionHost.showToast("已复制并打开系统分享交接");
        }
    }
}
