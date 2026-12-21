package com.siyuan.giftclaim;

import org.json.JSONObject;

/**
 * Runs the app's own Net.put against real GitHub (throwaway branch, the workflow's token):
 * a Chinese text file and a binary file must come back byte for byte, and uploading an
 * existing file again (a retried upload) must not fail.
 */
public class UploadCheck {
    public static void main(String[] a) throws Exception {
        String token = System.getenv("GH_TOKEN"), repo = a[0], branch = a[1];
        String dir = "runs/2026-12-22/123-WARN/";
        byte[] text = "# 测试报告 中文\n✅ ⚠️ ❌\n".getBytes("UTF-8");
        byte[] bin = new byte[256];
        for (int i = 0; i < bin.length; i++) bin[i] = (byte) i;
        Net.put(token, repo, dir + "report.md", text, "上传测试", branch);
        Net.put(token, repo, dir + "evidence/x-1-warn.jpg", bin, "上传测试 二进制", branch);
        Net.put(token, repo, dir + "report.md", "again".getBytes("UTF-8"), "重复上传", branch);
        int fails = 0;
        fails += same(token, repo, branch, dir + "report.md", text) ? 0 : 1;
        fails += same(token, repo, branch, dir + "evidence/x-1-warn.jpg", bin) ? 0 : 1;
        System.out.println(fails == 0 ? "UPLOAD CHECK PASS" : "UPLOAD CHECK FAIL " + fails);
        System.exit(fails == 0 ? 0 : 1);
    }

    static boolean same(String token, String repo, String branch, String path, byte[] want) throws Exception {
        Net.Reply r = Net.http("GET", "https://api.github.com/repos/" + repo + "/contents/"
                + java.net.URLEncoder.encode(path, "UTF-8").replace("%2F", "/") + "?ref=" + branch, token, null);
        byte[] got = android.util.Base64.decode(new JSONObject(r.body).optString("content"), android.util.Base64.DEFAULT);
        boolean ok = java.util.Arrays.equals(want, got);
        System.out.println((ok ? "  ✅ " : "  ❌ ") + path + " (" + r.status + ", " + got.length + " bytes)");
        return ok;
    }
}
