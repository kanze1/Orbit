package com.limelight;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;

/** Read only packaged text, without interpreting HTML or fetching remote resources. */
final class OrbitNotices {
    private OrbitNotices() {}

    static void show(Activity activity) {
        new AlertDialog.Builder(activity).setTitle("Orbit " + BuildConfig.VERSION_NAME + " · 开源许可")
                .setMessage("© 2026 kanze1\n基于 Artemis、Moonlight 和 EasyTier。\n\n"
                        + "Orbit 依据 GNU GPL 第 3 版分发。EasyTier 及其使用受 GNU LGPL 第 3 版约束。"
                        + "允许按许可修改、重新链接和再分发，不提供担保。各组件保留原作者署名和相应许可。"
                        + "\n\n源码与重建材料\nhttps://github.com/kanze1/Orbit/releases")
                .setNegativeButton("关闭", null)
                .setPositiveButton("查看许可原文", (dialog, which) -> open(activity, "licenses")).show();
    }

    private static void open(Activity activity, String path) {
        try {
            String[] files = activity.getAssets().list(path);
            String title = path.equals("licenses") ? "开源许可" : path.substring(path.lastIndexOf('/') + 1);
            AlertDialog.Builder dialog = new AlertDialog.Builder(activity).setTitle(title).setNegativeButton("关闭", null);
            if (files != null && files.length > 0) {
                Arrays.sort(files);
                dialog.setItems(files, (d, which) -> open(activity, path + "/" + files[which]));
            } else {
                // Lay out long notices in small sections instead of a multi-megabyte TextView.
                ArrayList<String> sections = new ArrayList<>();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        activity.getAssets().open(path), StandardCharsets.UTF_8))) {
                    StringBuilder block = new StringBuilder();
                    for (String line; (line = reader.readLine()) != null;) {
                        block.append(line).append('\n');
                        if (block.length() >= 1800) {
                            sections.add(block.toString());
                            block.setLength(0);
                        }
                    }
                    if (block.length() > 0) sections.add(block.toString());
                }
                dialog.setAdapter(new ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1, sections) {
                    @Override public View getView(int position, View recycled, ViewGroup parent) {
                        TextView text = (TextView) super.getView(position, recycled, parent);
                        text.setSingleLine(false);
                        text.setTextSize(14);
                        text.setLayoutParams(new android.widget.AbsListView.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                        text.setTextIsSelectable(true);
                        return text;
                    }
                    @Override public boolean isEnabled(int position) { return false; }
                    @Override public boolean areAllItemsEnabled() { return false; }
                }, null);
            }
            if (path.contains("/")) dialog.setNeutralButton("上一级",
                    (d, which) -> open(activity, path.substring(0, path.lastIndexOf('/'))));
            dialog.show();
        } catch (IOException error) {
            Toast.makeText(activity, "未能打开许可文件，请查看源码仓库。", Toast.LENGTH_LONG).show();
        }
    }
}
