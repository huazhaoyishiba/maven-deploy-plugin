package com.mcp.deploy.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MavenBuildArtifactsTest {
    @TempDir Path project;

    private Path artifact(String path) throws IOException {
        Path jar = project.resolve(path);
        Files.createDirectories(jar.getParent());
        return Files.createFile(jar);
    }

    @Test
    void ignoresUnbuiltModulesAndAcceptsChunkedColoredOutput() throws IOException {
        Path selected = artifact("api/target/my app.jar");
        artifact("other/target/newer.jar");
        MavenBuildArtifacts run = new MavenBuildArtifacts();
        run.append("\u001b[32m[INFO]\u001b[0m Building j");
        run.append("ar: " + selected + "\r\n[INFO] Building jar: " + project.resolve("api/target/my app-sources.jar"));
        assertEquals(selected, run.resolve(project));
    }

    @Test
    void refusesMissingEvidenceAndAmbiguousReactorBuild() throws IOException {
        Path a = artifact("a/target/app.jar");
        Path b = artifact("b/target/app.jar");
        MavenBuildArtifacts run = new MavenBuildArtifacts();
        assertThrows(IOException.class, () -> run.resolve(project));
        run.append("[INFO] Building jar: " + a + "\n[INFO] Building jar: " + b);
        assertThrows(IOException.class, () -> run.resolve(project));
    }

    @Test
    void recognizesRepackagedMainArtifactAndRejectsOutsideProject() throws IOException {
        Path jar = artifact("service/target/app.jar");
        MavenBuildArtifacts run = new MavenBuildArtifacts();
        run.append("[INFO] Replacing main artifact " + jar + " with repackaged archive\n");
        assertEquals(jar, run.resolve(project));
        Path other = Files.createDirectories(project.resolve("other"));
        assertThrows(IOException.class, () -> run.resolve(other));
    }
}
