package com.racso.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Programmatic opt-in AI control panel overlay (local HTML only, default off).
 */
final class AiControlDrawer {

    interface Host {
        void onDrawerVisibilityChanged(boolean visible);
        void showToast(String msg);
    }

    private final Activity activity;
    private final AiControlSession session;
    private final Host host;

    private final LinearLayout container;
    private final TextView statusLabel;
    private final TextView toggleButton;
    private final LinearLayout controlsBox;
    private final TextView outputView;
    private final EditText idInput;
    private final EditText valueInput;
    private final EditText jsonInput;

    private boolean visible = false;
    private String lastOutputJson = "";

    AiControlDrawer(Activity activity, AiControlSession session, Host host) {
        this.activity = activity;
        this.session = session;
        this.host = host;

        container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackground(UiStyle.roundedRect(activity, 0xF2101520, UiStyle.BORDER_SUBTLE, 18));
        int pad = UiStyle.dp(activity, 14);
        container.setPadding(pad, pad, pad, pad);
        container.setVisibility(View.GONE);
        container.setClickable(true);

        // Header row
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(activity);
        title.setText("AI 操控（仅当前本地 HTML）");
        title.setTextColor(UiStyle.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(title, titleLp);

        TextView closeBtn = UiStyle.makeHudChip(activity, "收起");
        closeBtn.setOnClickListener((v) -> hide());
        header.addView(closeBtn);
        container.addView(header);

        statusLabel = new TextView(activity);
        statusLabel.setTextColor(UiStyle.TEXT_SECONDARY);
        statusLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = UiStyle.dp(activity, 6);
        container.addView(statusLabel, stLp);
        statusLabel.setOnClickListener(v->{
            if(session.getActiveSocketName().isEmpty())return;
            if(session.isEnabled())new AlertDialog.Builder(activity).setTitle("USB 配对 · 请勿分享")
               .setMessage(session.getActiveSocketName()+"\n"+session.getSessionToken())
               .setPositiveButton("关闭",null).show();
        });

        // Enable / revoke row
        LinearLayout authRow = new LinearLayout(activity);
        authRow.setOrientation(LinearLayout.HORIZONTAL);
        authRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams authLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        authLp.topMargin = UiStyle.dp(activity, 10);

        toggleButton = UiStyle.makePillButton(activity, "开启当前页 AI 操控", true);
        toggleButton.setOnClickListener((v) -> {
            if (session.isEnabled()) {
                session.revoke(true, "已手动停止本地 AI 操控会话");
                refreshState();
            } else {
                promptOptInConsent();
            }
        });
        authRow.addView(toggleButton);

        TextView copyTokenBtn = UiStyle.makeHudChip(activity, "复制结果");
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cpLp.setMarginStart(UiStyle.dp(activity, 8));
        copyTokenBtn.setLayoutParams(cpLp);
        copyTokenBtn.setOnClickListener((v) -> {
            if (lastOutputJson == null || lastOutputJson.isEmpty()) {
                AiControlDrawer.this.host.showToast("暂无可复制的输出结果");
                return;
            }
            ClipboardManager cm = (ClipboardManager) AiControlDrawer.this.activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Racso AI Result", lastOutputJson));
            }
            AiControlDrawer.this.host.showToast("已复制 JSON 结果到剪贴板");
        });
        authRow.addView(copyTokenBtn);
        container.addView(authRow, authLp);

        // Controls box (visible only while enabled)
        controlsBox = new LinearLayout(activity);
        controlsBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctrlLp.topMargin = UiStyle.dp(activity, 10);

        // Quick action chips row
        HorizontalScrollView quickScroll = new HorizontalScrollView(activity);
        quickScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout quickRow = new LinearLayout(activity);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);

        addQuickAction(quickRow, "Snapshot", "snapshot", null);
        addQuickAction(quickRow, "Status", "status", null);
        addQuickAction(quickRow, "Shot", "shot", null);
        addQuickAction(quickRow, "↓ 滚动", "scroll", jsonPair("direction", "down"));
        addQuickAction(quickRow, "↑ 滚动", "scroll", jsonPair("direction", "up"));
        addQuickAction(quickRow, "→ 翻页", "key", jsonPair("key", "ArrowRight"));
        addQuickAction(quickRow, "← 翻页", "key", jsonPair("key", "ArrowLeft"));
        addQuickAction(quickRow, "Space", "key", jsonPair("key", "Space"));
        addQuickAction(quickRow, "Enter", "key", jsonPair("key", "Enter"));

        quickScroll.addView(quickRow);
        controlsBox.addView(quickScroll);

        // Targeted click / fill / key row
        LinearLayout targetRow = new LinearLayout(activity);
        targetRow.setOrientation(LinearLayout.HORIZONTAL);
        targetRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = UiStyle.dp(activity, 8);

        idInput = UiStyle.makeInput(activity, "#编号");
        idInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams idLp = new LinearLayout.LayoutParams(UiStyle.dp(activity, 68), ViewGroup.LayoutParams.WRAP_CONTENT);
        idLp.setMarginEnd(UiStyle.dp(activity, 6));
        targetRow.addView(idInput, idLp);

        valueInput = UiStyle.makeInput(activity, "文本或按键 (如 Hello / Tab)");
        LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        valLp.setMarginEnd(UiStyle.dp(activity, 6));
        targetRow.addView(valueInput, valLp);

        TextView clickBtn = UiStyle.makeHudChip(activity, "点击");
        clickBtn.setOnClickListener((v) -> {
            int id = parseId();
            if (id < 1) {
                AiControlDrawer.this.host.showToast("请输入正整数元素编号");
                return;
            }
            JSONObject p = new JSONObject();
            try {
                p.put("id", id);
            } catch (JSONException ignored) {
            }
            runCommand("click", p);
        });
        targetRow.addView(clickBtn);

        TextView fillBtn = UiStyle.makeHudChip(activity, "填入");
        fillBtn.setOnClickListener((v) -> {
            int id = parseId();
            if (id < 1) {
                AiControlDrawer.this.host.showToast("请输入正整数元素编号");
                return;
            }
            JSONObject p = new JSONObject();
            try {
                p.put("id", id);
                p.put("text", valueInput.getText().toString());
            } catch (JSONException ignored) {
            }
            runCommand("fill", p);
        });
        targetRow.addView(fillBtn);

        TextView keyBtn = UiStyle.makeHudChip(activity, "按键");
        keyBtn.setOnClickListener((v) -> {
            String k = valueInput.getText().toString().trim();
            if (k.isEmpty()) {
                AiControlDrawer.this.host.showToast("请在右侧输入框填写按键名");
                return;
            }
            runCommand("key", jsonPair("key", k));
        });
        targetRow.addView(keyBtn);

        controlsBox.addView(targetRow, tLp);

        // Structured JSON command bar (strict allowlist only)
        LinearLayout jsonRow = new LinearLayout(activity);
        jsonRow.setOrientation(LinearLayout.HORIZONTAL);
        jsonRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams jLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        jLp.topMargin = UiStyle.dp(activity, 8);

        jsonInput = UiStyle.makeInput(activity, "{\"cmd\":\"snapshot\"}");
        jsonInput.setTypeface(Typeface.MONOSPACE);
        jsonInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams jiLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        jiLp.setMarginEnd(UiStyle.dp(activity, 6));
        jsonRow.addView(jsonInput, jiLp);

        TextView runJsonBtn = UiStyle.makeHudChip(activity, "执行 JSON");
        runJsonBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String raw = jsonInput.getText().toString().trim();
                if (raw.isEmpty()) {
                    raw = "{\"cmd\":\"snapshot\"}";
                }
                AiControlDrawer.this.session.executeFromUi(raw, new AiControlSession.CommandCallback() {
                    @Override
                    public void onComplete(final JSONObject response) {
                        displayResponse(response);
                    }
                });
            }
        });
        jsonRow.addView(runJsonBtn);
        controlsBox.addView(jsonRow, jLp);

        // Output console
        ScrollView outScroll = new ScrollView(activity);
        outScroll.setBackground(UiStyle.roundedRect(activity, 0xFF090D14, UiStyle.BORDER_SUBTLE, 10));
        LinearLayout.LayoutParams outLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiStyle.dp(activity, 148));
        outLp.topMargin = UiStyle.dp(activity, 8);

        outputView = new TextView(activity);
        outputView.setTextColor(0xFFCBD5E1);
        outputView.setTypeface(Typeface.MONOSPACE);
        outputView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        int op = UiStyle.dp(activity, 10);
        outputView.setPadding(op, op, op, op);
        outputView.setTextIsSelectable(true);
        outputView.setText("已就绪：点击 Snapshot 获取当前页面可见元素编号与文本。\n仅支持白名单命令：status / snapshot / click / key / fill / scroll / shot。");
        outScroll.addView(outputView);
        controlsBox.addView(outScroll, outLp);

        container.addView(controlsBox, ctrlLp);
        refreshState();
    }

    View getView() {
        return container;
    }

    FrameLayout.LayoutParams createLayoutParams() {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        int m = UiStyle.dp(activity, 12);
        lp.setMargins(m, m, m, m);
        return lp;
    }

    boolean isVisible() {
        return visible;
    }

    void toggle() {
        if (visible) {
            hide();
        } else {
            show();
        }
    }

    void show() {
        visible = true;
        refreshState();
        container.setVisibility(View.VISIBLE);
        host.onDrawerVisibilityChanged(true);
    }

    void hide() {
        if (!visible) {
            return;
        }
        visible = false;
        container.setVisibility(View.GONE);
        host.onDrawerVisibilityChanged(false);
    }

    void refreshState() {
        boolean localReady = session.isLocalPageBound();
        boolean active = localReady && session.isEnabled();
        if (active) {
            statusLabel.setText("状态：已授权当前本地页面「" + session.getBoundTitle()
                    + "」· 仅本页有效，退后台撤销。点此查看 USB 配对信息");
            statusLabel.setTextColor(0xFFFCA5A5);
            toggleButton.setText("停止 AI 操控");
            toggleButton.setBackground(UiStyle.rippleRounded(activity, UiStyle.BG_AI_ACTIVE, UiStyle.BORDER_DANGER, 18));
            toggleButton.setTextColor(0xFFFECACA);
            controlsBox.setVisibility(View.VISIBLE);
        } else if (localReady) {
            statusLabel.setText("状态：默认关闭（可为「" + session.getBoundTitle()
                    + "」单页授权，不执行任意 JS，不开公网/本地 TCP 端口）");
            statusLabel.setTextColor(UiStyle.TEXT_SECONDARY);
            toggleButton.setText("开启当前页 AI 操控");
            toggleButton.setBackground(UiStyle.rippleRounded(activity, UiStyle.ACCENT, 0, 18));
            toggleButton.setTextColor(0xFF07111F);
            toggleButton.setEnabled(true);
            controlsBox.setVisibility(View.GONE);
        } else {
            statusLabel.setText("状态：不可用（出于安全限制，AI 操控仅支持已打开的本地 HTML 文件，禁止用于远程网址）");
            statusLabel.setTextColor(UiStyle.TEXT_MUTED);
            toggleButton.setText("仅支持本地 HTML");
            toggleButton.setBackground(UiStyle.rippleRounded(activity, UiStyle.BG_PILL, UiStyle.BORDER_SUBTLE, 18));
            toggleButton.setTextColor(UiStyle.TEXT_MUTED);
            toggleButton.setEnabled(false);
            controlsBox.setVisibility(View.GONE);
        }
    }

    private void promptOptInConsent() {
        if (!session.isLocalPageBound()) {
            host.showToast("请先打开一个本地 HTML 文件或文件夹");
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle("开启当前页本地 AI 操控？")
                .setMessage(
                        "目标页面：" + session.getBoundTitle() + "\n\n" +
                        "安全边界：\n" +
                        "• 仅对当前本地 HTML 页面生效，默认关闭。\n" +
                        "• 仅开放 7 项白名单动作（status / snapshot / click / key / fill / scroll / shot），严格禁止任意 JS 执行，自动排除密码与文件输入框。\n" +
                        "• 不监听任何网络或 TCP 端口；允许已授权的 ADB 电脑使用本页配对码控制。请仅与可信电脑配对。\n" +
                        "• 切换页面、重载、返回主页或应用退到后台时立即自动撤销授权。"
                )
                .setPositiveButton("仅对此页开启", (dialog, which) -> {
                    session.enableForCurrentLocalPage();
                    refreshState();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void addQuickAction(LinearLayout row, String label, final String cmd, final JSONObject params) {
        TextView chip = UiStyle.makeHudChip(activity, label);
        chip.setOnClickListener((v) -> runCommand(cmd, params));
        row.addView(chip);
    }

    private void runCommand(String cmd, JSONObject params) {
        session.executeSimpleCommand(cmd, params, (response) -> displayResponse(response));
    }

    private void displayResponse(final JSONObject response) {
        activity.runOnUiThread(() -> {
            try {
                lastOutputJson = response.toString(2);
            } catch (JSONException e) {
                lastOutputJson = response.toString();
            }
            outputView.setText(formatFriendlyOutput(response, lastOutputJson));
        });
    }

    private static String formatFriendlyOutput(JSONObject response, String prettyJson) {
        if (!response.optBoolean("ok", false)) {
            return "错误：" + response.optString("error", "执行失败");
        }
        JSONObject data = response.optJSONObject("data");
        if (data != null && data.has("elements") && data.has("text")) {
            JSONArray els = data.optJSONArray("elements");
            StringBuilder sb = new StringBuilder();
            sb.append("标题：").append(data.optString("title", "")).append("\n");
            sb.append("可见交互元素 (").append(els == null ? 0 : els.length()).append(")：\n");
            if (els != null) {
                int show = Math.min(els.length(), 25);
                for (int i = 0; i < show; i++) {
                    JSONObject item = els.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    sb.append("#").append(item.optInt("id")).append(" [").append(item.optString("tag"));
                    String type = item.optString("type", "");
                    if (!type.isEmpty()) {
                        sb.append(":").append(type);
                    }
                    sb.append("] ").append(item.optString("text", "")).append("\n");
                }
                if (els.length() > show) {
                    sb.append("…（完整结果共 ").append(els.length()).append(" 项，点击「复制结果」获取完整 JSON）\n");
                }
            }
            return sb.toString();
        }
        return prettyJson;
    }

    private int parseId() {
        try {
            return Integer.parseInt(idInput.getText().toString().trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static JSONObject jsonPair(String k, String v) {
        JSONObject o = new JSONObject();
        try {
            o.put(k, v);
        } catch (JSONException ignored) {
        }
        return o;
    }
}
