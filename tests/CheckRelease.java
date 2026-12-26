import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 本地构建检查，不编入 APK。错误信息不输出疑似凭据。 */
public final class CheckRelease {
    private static final Pattern ID = Pattern.compile("[0-9]{9,}");
    private static final Pattern KEY = Pattern.compile("sk-[a-zA-Z0-9_-]{20,}");

    private static void check(String text, String file) {
        if (ID.matcher(text).find() || KEY.matcher(text).find()) {
            throw new IllegalStateException("请排查可能的预设学号或密钥 " + file);
        }
    }

    public static void main(String[] args) throws Exception {
        String prefs = Files.readString(Path.of(args[0]));
        for (String key : new String[]{"sid", "njustId", "njustPass", "schoolPassword", "aiKey"}) {
            String expected = "sp.getString(\"" + key + "\", \"\")";
            if (!prefs.contains(expected) || prefs.replace(expected, "").contains("getString(\"" + key + "\"")) {
                throw new IllegalStateException("必须使用空默认值 " + key);
            }
        }
        try (ZipFile apk = new ZipFile(args[1])) {
            Enumeration<? extends ZipEntry> files = apk.entries();
            while (files.hasMoreElements()) {
                ZipEntry entry = files.nextElement();
                String file = entry.getName();
                // 签名证书含有效期时间戳，不是应用数据。
                if (file.startsWith("META-INF/") || entry.isDirectory()) continue;
                if (!(file.equals("AndroidManifest.xml") || file.equals("resources.arsc")
                        || file.startsWith("res/") || file.matches("classes[0-9]*\\.dex"))) {
                    throw new IllegalStateException("请检查额外的 APK 内容 " + file);
                }
                try (InputStream in = apk.getInputStream(entry)) {
                    byte[] bytes = in.readAllBytes();
                    check(new String(bytes, StandardCharsets.ISO_8859_1).replace("\0", ""), file);
                }
            }
        }
        System.out.println("已核对登录默认值及 APK 代码和资源中的长数字、密钥标记");
    }
}
