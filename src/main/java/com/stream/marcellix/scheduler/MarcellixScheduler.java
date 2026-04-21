package com.stream.marcellix.scheduler;

import com.stream.marcellix.model.Movie;
import com.stream.marcellix.model.MovieStatus;
import com.stream.marcellix.repository.MovieRepository;
import com.stream.marcellix.service.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.File;
import java.time.LocalDateTime;
import java.util.List;

@Component
@Slf4j
@RequiredArgsConstructor
public class MarcellixScheduler {

    private final ScraperService scraperService;
    private final EmailService emailService;
    private final DownloadService downloadService;
    private final MovieRepository movieRepository;
    private final StorageService storageService;

    @Scheduled(cron = "0 0 */6 * * *")
    public void runScraper() {
        log.info("Scheduled task: Scraper");
        scraperService.scrapeAll();
    }

    @Scheduled(cron = "0 0 18 * * *")
    public void runDigest() {
        log.info("Scheduled task: Email Digest");
        emailService.sendDailyDigest();
    }

    @Scheduled(fixedRateString = "${marcellix.email.poll-interval-ms:60000}")
    public void runEmailPolling() {
        log.debug("Scheduled task: Email Polling for APPROVE/REJECT replies");
        emailService.pollForReplies();
    }

    @Scheduled(fixedRate = 30000)
    public void monitorDownloads() {
        log.debug("Scheduled task: Download Monitoring");
        downloadService.processApprovedDownloads();
        downloadService.monitorProgress();
    }

    @Scheduled(cron = "0 0 3 * * SUN")
    public void runCleanup() {
        log.info("Scheduled task: Weekly Cleanup");
        LocalDateTime thirtyDaysAgo = LocalDateTime.now().minusDays(30);
        
        // Delete rejected/failed or old pending movies
        List<Movie> toCleanup = movieRepository.findByDateFoundBeforeAndStatusNot(thirtyDaysAgo, MovieStatus.COMPLETED);
        for (Movie m : toCleanup) {
            movieRepository.delete(m);
            log.info("Cleaned up database entry for old/rejected movie: {}", m.getTitle());
        }

        // Check disk space and delete oldest completed movies if under 50GB
        while (storageService.getFreeSpaceGb() < 50) {
            log.warn("Free disk space below 50GB, deleting oldest movie...");
            List<Movie> completed = movieRepository.findByStatus(MovieStatus.COMPLETED);
            if (completed.isEmpty()) break;
            
            Movie oldest = completed.stream()
                    .min((m1, m2) -> m1.getDateDownloaded().compareTo(m2.getDateDownloaded()))
                    .get();
            
            if (oldest.getLocalPath() != null) {
                new File(oldest.getLocalPath()).delete();
            }
            movieRepository.delete(oldest);
            log.info("Deleted oldest movie to free space: {}", oldest.getTitle());
        }
    }
}
