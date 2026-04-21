package com.stream.marcellix.service;

import com.stream.marcellix.config.MarcellixProperties;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Service
@Slf4j
@RequiredArgsConstructor
public class StorageService {

    private final MarcellixProperties properties;

    @PostConstruct
    public void init() {
        createDirectory(properties.getStorage().getRootPath());
        createDirectory(properties.getStorage().getMoviesPath());
        createDirectory(properties.getStorage().getLogsPath());
    }

    private void createDirectory(String path) {
        try {
            Files.createDirectories(Paths.get(path));
            log.info("Created/Verified directory: {}", path);
        } catch (IOException e) {
            log.error("Failed to create directory: {}", path, e);
        }
    }

    public long getFreeSpaceBytes() {
        return new File(properties.getStorage().getRootPath()).getFreeSpace();
    }

    public long getFreeSpaceGb() {
        return getFreeSpaceBytes() / (1024 * 1024 * 1024);
    }

    public void moveFile(String source, String target) throws IOException {
        Path sourcePath = Paths.get(source);
        Path targetPath = Paths.get(target);
        Files.createDirectories(targetPath.getParent());
        Files.move(sourcePath, targetPath);
    }
}
