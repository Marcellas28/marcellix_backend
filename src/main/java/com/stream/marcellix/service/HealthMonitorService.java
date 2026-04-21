package com.stream.marcellix.service;

import com.stream.marcellix.config.MarcellixProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

@Service
@Slf4j
@RequiredArgsConstructor
public class HealthMonitorService implements HealthIndicator {

    private final MarcellixProperties properties;
    private final EmailService emailService;
    private final StorageService storageService;
    private final RestTemplate restTemplate;

    @Override
    public Health health() {
        boolean qbitUp = checkQbittorrent();
        if (qbitUp) {
            return Health.up().withDetail("qBittorrent", "Available").build();
        }
        return Health.down().withDetail("qBittorrent", "Unreachable").build();
    }

    private boolean checkQbittorrent() {
        try {
            restTemplate.getForEntity(properties.getQbittorrent().getUrl() + "/api/v2/app/version", String.class);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Scheduled(fixedRate = 300000) // Every 5 minutes
    public void criticalChecks() {
        if (!checkQbittorrent()) {
            emailService.sendAlert("qBittorrent Unreachable", "Marcellix cannot connect to qBittorrent at " + properties.getQbittorrent().getUrl());
        }

        if (storageService.getFreeSpaceGb() < 5) {
            emailService.sendAlert("Disk Space Critical", "Free disk space is below 5GB on " + properties.getStorage().getRootPath());
        }
    }
}
