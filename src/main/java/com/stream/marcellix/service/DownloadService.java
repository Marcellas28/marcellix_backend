package com.stream.marcellix.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.stream.marcellix.config.MarcellixProperties;
import com.stream.marcellix.model.Movie;
import com.stream.marcellix.model.MovieStatus;
import com.stream.marcellix.repository.MovieRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class DownloadService {

    private final MovieRepository movieRepository;
    private final MarcellixProperties properties;
    private final StorageService storageService;
    private final EmailService emailService;
    private final TranscodeService transcodeService;
    private final RestTemplate restTemplate;
    private String sidCookie;
    private boolean downloadsPaused = false;

    public void processApprovedDownloads() {
        if (downloadsPaused) {
            log.info("Downloads are paused, skipping processing");
            return;
        }
        List<Movie> approved = movieRepository.findByStatus(MovieStatus.APPROVED);
        for (Movie m : approved) {
            startDownload(m);
        }
    }

    public void pauseDownloads() {
        this.downloadsPaused = true;
        log.info("Downloads paused");
    }

    public void resumeDownloads() {
        this.downloadsPaused = false;
        log.info("Downloads resumed");
    }

    public boolean isDownloadsPaused() {
        return downloadsPaused;
    }

    public void stopAllDownloads() {
        // Reject all currently downloading movies back to APPROVED status
        List<Movie> downloading = movieRepository.findByStatus(MovieStatus.DOWNLOADING);
        for (Movie m : downloading) {
            m.setStatus(MovieStatus.APPROVED);
            m.setLastError("Download stopped by user");
            movieRepository.save(m);
            log.info("Stopped download for: {}", m.getTitle());
        }
        downloadsPaused = true;
        log.info("All downloads stopped and paused");
    }

    private void login() {
        try {
            MultiValueMap<String, String> map = new LinkedMultiValueMap<>();
            map.add("username", properties.getQbittorrent().getUsername());
            map.add("password", properties.getQbittorrent().getPassword());

            ResponseEntity<String> response = restTemplate.postForEntity(
                    properties.getQbittorrent().getUrl() + "/api/v2/auth/login",
                    map, String.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                List<String> cookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
                if (cookies != null && !cookies.isEmpty()) {
                    sidCookie = cookies.get(0).split(";")[0];
                    log.info("Logged into qBittorrent, SID: {}", sidCookie);
                }
            }
        } catch (Exception e) {
            log.error("qBittorrent login failed", e);
        }
    }

    private void startDownload(Movie movie) {
        if (sidCookie == null) login();
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set(HttpHeaders.COOKIE, sidCookie);
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, String> map = new LinkedMultiValueMap<>();
            map.add("urls", movie.getMagnetLink());
            map.add("savepath", properties.getStorage().getMoviesPath() + "/temp");

            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(map, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(
                    properties.getQbittorrent().getUrl() + "/api/v2/torrents/add",
                    request, String.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                movie.setStatus(MovieStatus.DOWNLOADING);
                movie.setDateDownloaded(LocalDateTime.now());
                movieRepository.save(movie);
                log.info("Started download for: {}", movie.getTitle());
            }
        } catch (Exception e) {
            log.error("Failed to start download for {}", movie.getTitle(), e);
            movie.setLastError(e.getMessage());
            movieRepository.save(movie);
        }
    }

    public void monitorProgress() {
        if (sidCookie == null) login();
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set(HttpHeaders.COOKIE, sidCookie);
            HttpEntity<Void> request = new HttpEntity<>(headers);

            ResponseEntity<JsonNode> response = restTemplate.exchange(
                    properties.getQbittorrent().getUrl() + "/api/v2/torrents/info?filter=completed",
                    HttpMethod.GET, request, JsonNode.class);

            if (response.getBody() != null && response.getBody().isArray()) {
                for (JsonNode torrent : response.getBody()) {
                    String magnetUri = torrent.get("magnet_uri").asText();
                    String hash = torrent.get("hash").asText();
                    String contentPath = torrent.get("content_path").asText();

                    movieRepository.findByMagnetLink(magnetUri).ifPresent(movie -> {
                        if (movie.getStatus() == MovieStatus.DOWNLOADING) {
                            finalizeDownload(movie, contentPath, hash);
                        }
                    });
                }
            }
        } catch (Exception e) {
            log.error("Error monitoring downloads", e);
            if (e.getMessage().contains("403")) sidCookie = null; // Reset cookie if unauthorized
        }
    }

    private void finalizeDownload(Movie movie, String tempPath, String hash) {
        try {
            log.info("Finalizing download for: {}", movie.getTitle());
            File tempFile = new File(tempPath);
            
            // If it's a directory (multiple files), find the largest .mp4/.mkv file
            File movieFile = findLargestVideoFile(tempFile);
            
            if (movieFile != null && movieFile.exists()) {
                String extension = getExtension(movieFile.getName());
                String targetFileName = String.format("%s_%s.%s", 
                    movie.getTitle().replaceAll("[^a-zA-Z0-9]", "_"), 
                    movie.getQuality(), 
                    extension);
                
                Path targetPath = Paths.get(properties.getStorage().getMoviesPath(), targetFileName);
                
                if (properties.getTranscode().isEnabled() && !extension.equalsIgnoreCase("mp4")) {
                    String mp4Path = targetPath.toString().substring(0, targetPath.toString().lastIndexOf(".")) + ".mp4";
                    transcodeService.convertToMp4(movieFile.getAbsolutePath(), mp4Path);
                    movie.setLocalPath(mp4Path);
                    // Optional: delete original if transcoded
                    // movieFile.delete();
                } else {
                    Files.move(movieFile.toPath(), targetPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    movie.setLocalPath(targetPath.toString());
                }
                
                movie.setStatus(MovieStatus.COMPLETED);
                movieRepository.save(movie);

                log.info("Movie moved to: {}", targetPath);
                
                // Cleanup torrent from qBittorrent
                removeTorrent(hash);
                
                emailService.sendAlert("Download Complete", "The movie '" + movie.getTitle() + "' is ready for streaming.");
            }
        } catch (Exception e) {
            log.error("Failed to finalize download for {}", movie.getTitle(), e);
        }
    }

    private File findLargestVideoFile(File file) {
        if (file.isFile()) return file;
        File[] files = file.listFiles();
        if (files == null) return null;
        File largest = null;
        for (File f : files) {
            if (f.isDirectory()) {
                File sub = findLargestVideoFile(f);
                if (largest == null || (sub != null && sub.length() > largest.length())) largest = sub;
            } else if (isVideoFile(f.getName())) {
                if (largest == null || f.length() > largest.length()) largest = f;
            }
        }
        return largest;
    }

    private boolean isVideoFile(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".avi") || n.endsWith(".mov");
    }

    private String getExtension(String name) {
        int idx = name.lastIndexOf('.');
        return idx > 0 ? name.substring(idx + 1) : "mp4";
    }

    private void removeTorrent(String hash) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set(HttpHeaders.COOKIE, sidCookie);
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, String> map = new LinkedMultiValueMap<>();
            map.add("hashes", hash);
            map.add("deleteFiles", "false"); // We already moved the movie file

            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(map, headers);
            restTemplate.postForEntity(
                    properties.getQbittorrent().getUrl() + "/api/v2/torrents/delete",
                    request, String.class);
        } catch (Exception e) {
            log.warn("Failed to remove torrent from qBittorrent", e);
        }
    }

    public void retryDownload(Long id) {
        if (downloadsPaused) {
            log.warn("Cannot retry download - downloads are paused");
            return;
        }
        movieRepository.findById(id).ifPresent(m -> {
            m.setStatus(MovieStatus.APPROVED);
            m.setDownloadAttempts(m.getDownloadAttempts() + 1);
            movieRepository.save(m);
            startDownload(m);
        });
    }
}
