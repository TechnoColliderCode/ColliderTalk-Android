package com.technocollider.collidertalk;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The "Add Server" / "Edit Server" dialog: TT Link tab and manual server information tab.
 * Pass existing = null to add a new server, or an entry to edit it.
 */
public class AddServerDialog {

    public interface Listener {
        void onServerSaved(ServerStore.ServerEntry entry);
    }

    public static void show(Activity activity, ServerStore.ServerEntry existing, Listener listener) {
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_add_server);

        final View linkPage = dialog.findViewById(R.id.linkPage);
        final View manualPage = dialog.findViewById(R.id.manualPage);
        final TextView tabLink = dialog.findViewById(R.id.tabLink);
        final TextView tabManual = dialog.findViewById(R.id.tabManual);
        final TextView dialogTitle = dialog.findViewById(R.id.dialogTitle);
        final EditText linkInput = dialog.findViewById(R.id.linkInput);
        final EditText nameInput = dialog.findViewById(R.id.nameInput);
        final EditText hostInput = dialog.findViewById(R.id.hostInput);
        final EditText tcpInput = dialog.findViewById(R.id.tcpInput);
        final EditText udpInput = dialog.findViewById(R.id.udpInput);
        final EditText userInput = dialog.findViewById(R.id.userInput);
        final EditText passInput = dialog.findViewById(R.id.passInput);
        final EditText chanInput = dialog.findViewById(R.id.chanInput);
        final TextView cancelButton = dialog.findViewById(R.id.cancelButton);
        final TextView saveButton = dialog.findViewById(R.id.saveButton);

        final boolean editing = existing != null;
        if (editing) {
            dialogTitle.setText("Edit Server");
            linkPage.setVisibility(View.GONE);
            manualPage.setVisibility(View.VISIBLE);
            styleTab(tabLink, false);
            styleTab(tabManual, true);
            nameInput.setText(existing.name);
            hostInput.setText(existing.host);
            tcpInput.setText(String.valueOf(existing.tcpPort));
            udpInput.setText(String.valueOf(existing.udpPort));
            userInput.setText(existing.username);
            passInput.setText(existing.password);
            chanInput.setText(existing.channel);
        }

        tabLink.setOnClickListener(v -> {
            linkPage.setVisibility(View.VISIBLE);
            manualPage.setVisibility(View.GONE);
            styleTab(tabLink, true);
            styleTab(tabManual, false);
        });
        tabManual.setOnClickListener(v -> {
            linkPage.setVisibility(View.GONE);
            manualPage.setVisibility(View.VISIBLE);
            styleTab(tabLink, false);
            styleTab(tabManual, true);
        });

        cancelButton.setOnClickListener(v -> dialog.dismiss());

        saveButton.setOnClickListener(v -> {
            ServerStore.ServerEntry entry = null;
            String linkText = linkInput.getText().toString().trim();
            if (!TextUtils.isEmpty(linkText) && !editing) {
                try {
                    entry = TTLink.parse(linkText);
                } catch (IllegalArgumentException first) {
                    String low = linkText.toLowerCase();
                    if (!low.startsWith("tt://") && !low.startsWith("teamtalk://")) {
                        try {
                            entry = TTLink.parse("tt://" + linkText);
                        } catch (IllegalArgumentException ignored) {
                            entry = null;
                        }
                    }
                }
                if (entry == null) {
                    Toast.makeText(activity, "Not a valid TeamTalk link.", Toast.LENGTH_SHORT).show();
                    return;
                }
            } else {
                String host = hostInput.getText().toString().trim();
                if (host.isEmpty()) {
                    Toast.makeText(activity, "Please enter a host address.", Toast.LENGTH_SHORT).show();
                    return;
                }
                entry = new ServerStore.ServerEntry();
                String name = nameInput.getText().toString().trim();
                entry.name = name.isEmpty() ? host : name;
                entry.host = host;
                entry.tcpPort = parseInt(tcpInput.getText().toString(), 10333);
                entry.udpPort = parseInt(udpInput.getText().toString(), 10333);
                entry.username = userInput.getText().toString().trim();
                entry.password = passInput.getText().toString();
                entry.channel = chanInput.getText().toString().trim();
                entry.encrypted = editing && existing.encrypted;
            }
            if (editing) {
                entry.id = existing.id;
                entry.nickname = existing.nickname;
                entry.lastConnected = existing.lastConnected;
            }
            listener.onServerSaved(entry);
            dialog.dismiss();
        });

        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0xFF1A1A1A));
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams();
            lp.copyFrom(w.getAttributes());
            lp.width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.94f);
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            w.setAttributes(lp);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    private static void styleTab(TextView tab, boolean active) {
        tab.setTextColor(active ? 0xFF00D4AA : 0xFF888888);
        tab.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        tab.setSelected(active);
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }
}
