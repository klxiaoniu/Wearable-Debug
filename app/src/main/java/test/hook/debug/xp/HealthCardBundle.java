package test.hook.debug.xp;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import test.hook.debug.BuildConfig;

/** 小米运动健康3.62.0健康页的YRN显示调整。 */
final class HealthCardBundle {
    private static final Pattern BUNDLE_MD5 = Pattern.compile("[0-9a-fA-F]{32}");
    private static final Pattern AQ_CARD = Pattern.compile(
            "\\.AqInterpretCard=\\(0,[\\w$]+\\.memo\\)\\(function\\([\\w$]+\\)\\{");
    private static final Pattern INQUIRY_BANNER = Pattern.compile(
            "\\.HealthBannerCard=\\(0,[\\w$]+\\.memo\\)\\(function\\([\\w$]+\\)\\{");
    private static final Pattern WOMAN_HEALTH_INQUIRY = Pattern.compile(
            "\\.HealthConsultCard=function\\(\\)\\{");
    private static final Pattern BLOOD_PRESSURE_INQUIRY = Pattern.compile(
            "[\\w$]+\\.default\\.createElement\\([\\w$]+\\.TouchableOpacity,\\{style:\\[[\\w$]+\\.card,"
                    + "[^()]*\\.createElement\\([\\w$]+\\.Text,[^()]*\\.trans\\(\"bp\\.banner\\.inquiry\"\\)");
    private static final Pattern SLEEP_REPORT_INQUIRY = Pattern.compile(
            "\\{label:[\\w$]+\\.I18n\\.trans\\(\"sleep\\.rhythm\\.detail\\.online\\.inquiry\"\\),value:\"consult\"\\},");
    private static final Pattern HOME_CAROUSEL = Pattern.compile(
            "[\\w$]+\\.default\\.createElement\\([\\w$]+\\.OperationalBanner,\\{width:[\\w$]+\\}\\)");
    private static final Pattern WEIGHT_DETAIL_PLAN = Pattern.compile(
            ",[\\w$]+&&[\\w$]+\\?[\\w$]+\\.default\\.createElement\\([\\w$]+\\.default,"
                    + "\\{source:\"weightManage\",calorieGoal:[\\w$]+,isMale:\"female\"!==[\\w$]+\\.gender\\}\\):null(?=\\))");

    private HealthCardBundle() {
    }

    // YRN按 <appName>/<module>/<urlmd5>/index.android.bundle 存放内置包和更新包。
    static boolean isHealthBundle(File source) {
        File version = source.getParentFile();
        return "index.android.bundle".equals(source.getName()) && version != null
                && BUNDLE_MD5.matcher(version.getName()).matches() && version.getParentFile() != null
                && "health".equals(version.getParentFile().getName());
    }

    static File forDisplay(File source, File codeCache) throws IOException {
        // 按宿主的包摘要和本模块的补丁版本缓存。先写临时文件，多进程只能读到完整副本。
        Path dir = Files.createDirectories(new File(codeCache, "wearable-debug-health").toPath());
        Path cached = dir.resolve(source.getParentFile().getName() + "-v"+ BuildConfig.VERSION_CODE +".bundle");
        if (Files.isRegularFile(cached)) return cached.toFile();

        Path temp = Files.createTempFile(dir, "health-", ".tmp");
        try {
            boolean changed = false;
            try (BufferedReader reader = Files.newBufferedReader(source.toPath());
                 BufferedWriter writer = Files.newBufferedWriter(temp)) {
                String line;
                boolean first = true;
                while ((line = reader.readLine()) != null) {
                    if (!first) writer.write('\n');
                    first = false;
                    String patched = patchHealthModule(line);
                    writer.write(patched);
                    changed |= !line.equals(patched);
                }
            }
            if (!changed) return source;
            try {
                Files.move(temp, cached, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                // 另一个加载线程或进程可能已发布相同版本的完整副本。
                if (!Files.isRegularFile(cached)) throw e;
            }
            return cached.toFile();
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    // 发行版Metro每行注册一个模块。以翻译键和组件结构同时定位，避免依赖模块编号。
    private static String patchHealthModule(String line) {
        if (!line.startsWith("__d(")) return line;
        // 体重日详情把减重方案和热量管理放在同一个带 onLayout 的容器里。
        if (line.contains(".WeightDayHeatManagementCard,") && line.contains("source:\"weightManage\"")) {
            return WEIGHT_DETAIL_PLAN.matcher(line).replaceFirst("");
        }
        // 健康首页“管理健康功能”下方的运营轮播。
        if (line.contains(".OperationalBanner,{width:")) {
            int footer = line.indexOf(".FooterButton,{cardCount:");
            Matcher carousel = HOME_CAROUSEL.matcher(line);
            if (footer >= 0 && carousel.find(footer)) {
                return line.substring(0, carousel.start()) + "null" + line.substring(carousel.end());
            }
        }
        // 睡眠节律周期报告的“更多”菜单，同时有下载、上传和删除操作。
        if (line.contains("\"sleep.rhythm.detail.online.inquiry\"") && line.contains("value:\"consult\"")) {
            return SLEEP_REPORT_INQUIRY.matcher(line).replaceFirst("");
        }
        Pattern target;
        boolean hideButton = false;
        if (line.contains("\"health.alipay.aq.new.title\"")) {
            target = AQ_CARD;
        } else if (line.contains("\"hr.banner.title\"")) {
            target = INQUIRY_BANNER;
        } else if (line.contains("\"womanHealth.consult.title\"")) {
            target = WOMAN_HEALTH_INQUIRY;
        } else if (line.contains("\"bp.banner.inquiry\"") && line.contains("\"bp.banner.research\"")) {
            // 血压页一行有两个按钮，研究入口使用 researchCard 样式。
            target = BLOOD_PRESSURE_INQUIRY;
            hideButton = true;
        } else {
            return line;
        }
        Matcher match = target.matcher(line);
        if (!match.find()) return line;
        int offset = hideButton ? match.start() : match.end();
        if (match.find()) return line;
        return line.substring(0, offset) + (hideButton ? "false&&" : "return null;") + line.substring(offset);
    }
}
