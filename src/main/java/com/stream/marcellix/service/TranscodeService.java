package com.stream.marcellix.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStreamReader;

@Service
@Slf4j
public class TranscodeService {

    public void convertToMp4(String inputPath, String outputPath) {
        log.info("Starting transcoding: {} to {}", inputPath, outputPath);
        try {
            ProcessBuilder pb = new ProcessBuilder(
                "ffmpeg", "-i", inputPath, 
                "-c:v", "libx264", "-crf", "23", "-preset", "medium", 
                "-c:a", "aac", "-b:a", "128k", 
                "-movflags", "+faststart", 
                outputPath
            );
            pb.redirectErrorStream(true);
            Process process = pb.start();
            
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    // Log occasionally or parse progress if needed
                }
            }
            
            int exitCode = process.waitFor();
            if (exitCode == 0) {
                log.info("Transcoding completed successfully: {}", outputPath);
            } else {
                log.error("Transcoding failed with exit code: {}", exitCode);
            }
        } catch (Exception e) {
            log.error("Error during transcoding", e);
        }
    }
}
