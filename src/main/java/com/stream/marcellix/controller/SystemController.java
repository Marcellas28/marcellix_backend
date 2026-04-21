package com.stream.marcellix.controller;

import com.stream.marcellix.service.DownloadService;
import com.stream.marcellix.service.EmailService;
import com.stream.marcellix.service.ScraperService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/system")
@RequiredArgsConstructor
public class SystemController {

    private final ScraperService scraperService;
    private final EmailService emailService;
    private final DownloadService downloadService;

    @PostMapping("/scrape")
    public ResponseEntity<Map<String, String>> triggerScrape() {
        new Thread(scraperService::scrapeAll).start();
        return ResponseEntity.ok(Map.of("message", "Scraping triggered in background"));
    }

    @PostMapping("/email-digest")
    public ResponseEntity<Map<String, String>> triggerEmailDigest() {
        emailService.sendDailyDigest();
        return ResponseEntity.ok(Map.of("message", "Daily digest email sent"));
    }

    @PostMapping("/downloads/pause")
    public ResponseEntity<Map<String, String>> pauseDownloads() {
        downloadService.pauseDownloads();
        return ResponseEntity.ok(Map.of("message", "Downloads paused"));
    }

    @PostMapping("/downloads/resume")
    public ResponseEntity<Map<String, String>> resumeDownloads() {
        downloadService.resumeDownloads();
        return ResponseEntity.ok(Map.of("message", "Downloads resumed"));
    }

    @PostMapping("/downloads/stop")
    public ResponseEntity<Map<String, String>> stopDownloads() {
        downloadService.stopAllDownloads();
        return ResponseEntity.ok(Map.of("message", "All downloads stopped and paused"));
    }

    @PostMapping("/downloads/status")
    public ResponseEntity<Map<String, Object>> getDownloadStatus() {
        return ResponseEntity.ok(Map.of(
            "paused", downloadService.isDownloadsPaused()
        ));
    }
}
