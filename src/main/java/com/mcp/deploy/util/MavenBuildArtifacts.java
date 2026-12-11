package com.mcp.deploy.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Output belongs to one Maven process, including interleaved reactor modules. */
public final class MavenBuildArtifacts {
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;]*m");
    private static final String BUILDING = "[INFO] Building jar: ";
    private static final String REPACKAGING = "[INFO] Replacing main artifact ";
    private static final int MAX_LINE = 32768;

    private final Set<Path> reported = new LinkedHashSet<>();
    private final StringBuilder pending = new StringBuilder();
    private boolean oversizedLine;
    private boolean uncertain;

    public synchronized void append(String chunk) {
        for (int i = 0; i < chunk.length(); i++) {
            char c = chunk.charAt(i);
            if (c == '\n' || c == '\r') {
                if (!oversizedLine) recordLine();
                else if (pending.indexOf("Building jar: ") >= 0 || pending.indexOf("Replacing main artifact ") >= 0) {
                    uncertain = true;
                }
                pending.setLength(0);
                oversizedLine = false;
            } else if (pending.length() < MAX_LINE) {
                pending.append(c);
            } else {
                oversizedLine = true;
            }
        }
    }

    private void recordLine() {
        if (pending.length() == 0) return;
        String line = ANSI.matcher(pending).replaceAll("").trim();
        String file;
        if (line.startsWith(BUILDING)) {
            file = line.substring(BUILDING.length());
        } else if (line.startsWith(REPACKAGING) && line.contains(" with repackaged archive")) {
            file = line.substring(REPACKAGING.length(), line.indexOf(" with repackaged archive"));
        } else {
            return;
        }
        try {
            Path path = Path.of(file.trim()).normalize();
            if (path.getFileName() == null || !JarResolver.isDeliverableJar(path.getFileName().toString())) return;
            if (path.isAbsolute()) reported.add(path);
            else uncertain = true;
        } catch (InvalidPathException e) {
            uncertain = true;
        }
    }

    public synchronized Path resolve(Path projectDir) throws IOException {
        if (oversizedLine) uncertain = true;
        else recordLine();
        if (uncertain || reported.isEmpty()) {
            throw new IOException("Maven 输出未能确认本次构建的 JAR，请检查构建输出或使用手动上传。");
        }
        if (reported.size() != 1) {
            throw new IOException("本次构建报告了多个 JAR，请单独构建需要部署的模块：" + List.copyOf(reported));
        }
        Path jar = reported.iterator().next();
        if (!Files.isRegularFile(jar) || !jar.toRealPath().startsWith(projectDir.toRealPath())) {
            throw new IOException("本次构建报告的 JAR 不在项目目录中或已不存在：" + jar);
        }
        return jar;
    }
}
