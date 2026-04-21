package com.stream.marcellix.controller;

import com.stream.marcellix.model.Movie;
import com.stream.marcellix.model.MovieStatus;
import com.stream.marcellix.service.DownloadService;
import com.stream.marcellix.service.MovieService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.io.*;
import java.nio.file.*;
import java.util.Optional;
import java.util.Map;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
@Slf4j
public class MovieController {

    private final MovieService movieService;
    private final DownloadService downloadService;

    @GetMapping("/movies")
    public Page<Movie> getMovies(@RequestParam(defaultValue = "COMPLETED") MovieStatus status,
                                 @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "20") int size) {
        return movieService.getMoviesByStatus(status, PageRequest.of(page, size));
    }

    @GetMapping("/movies/search")
    public Page<Movie> search(@RequestParam String query,
                              @RequestParam(defaultValue = "0") int page,
                              @RequestParam(defaultValue = "20") int size) {
        return movieService.searchMovies(query, PageRequest.of(page, size));
    }

    @GetMapping("/stats")
    public Map<String, Object> getStats() {
        return movieService.getStats();
    }

    @PostMapping("/download/retry/{id}")
    public void retry(@PathVariable Long id) {
        downloadService.retryDownload(id);
    }

    /**
     * Find the actual video file by searching common locations.
     * Handles cases where file might still be in temp directory.
     */
    private File findVideoFile(Movie movie) {
        if (movie == null || movie.getLocalPath() == null) {
            return null;
        }
        
        // First try the stored path
        File videoFile = new File(movie.getLocalPath());
        if (videoFile.exists() && videoFile.canRead()) {
            log.debug("Found video at stored path: {}", movie.getLocalPath());
            return videoFile;
        }
        
        // Try the parent directory (in case file was moved)
        String fileName = movie.getLocalPath();
        int lastSlash = Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\'));
        if (lastSlash > 0) {
            String dirPath = fileName.substring(0, lastSlash);
            File dir = new File(dirPath);
            if (dir.exists() && dir.isDirectory()) {
                // Search for video files in this directory
                File[] files = dir.listFiles((d, name) -> {
                    String n = name.toLowerCase();
                    return n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".avi") || 
                           n.endsWith(".mov") || n.endsWith(".webm") || n.endsWith(".m4v");
                });
                if (files != null && files.length > 0) {
                    // Return the largest file (likely the main movie)
                    File largest = files[0];
                    for (File f : files) {
                        if (f.length() > largest.length()) {
                            largest = f;
                        }
                    }
                    log.debug("Found video in parent directory: {}", largest.getAbsolutePath());
                    return largest;
                }
            }
        }
        
        // Try C:/Marcellix/movies (default location)
        File defaultDir = new File("C:/Marcellix/movies");
        if (defaultDir.exists() && defaultDir.isDirectory()) {
            File[] files = defaultDir.listFiles((d, name) -> {
                String n = name.toLowerCase();
                return n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".avi") || 
                       n.endsWith(".mov") || n.endsWith(".webm") || n.endsWith(".m4v");
            });
            if (files != null && files.length > 0) {
                // Try to match by movie title
                String title = movie.getTitle() != null ? movie.getTitle().toLowerCase() : "";
                for (File f : files) {
                    if (f.getName().toLowerCase().contains(title.replace(" ", ".").replace(":", ""))) {
                        log.debug("Found video by title match: {}", f.getAbsolutePath());
                        return f;
                    }
                }
                // Otherwise return the largest file
                File largest = files[0];
                for (File f : files) {
                    if (f.length() > largest.length()) {
                        largest = f;
                    }
                }
                log.debug("Found video in movies directory: {}", largest.getAbsolutePath());
                return largest;
            }
        }
        
        log.warn("Video file not found for movie: {} (path: {})", movie.getTitle(), movie.getLocalPath());
        return null;
    }

    /**
     * Streaming endpoint that properly supports HTTP Range requests for video seeking.
     * Returns partial content when Range header is present, otherwise streams full video.
     */
    @GetMapping("/stream/{id}")
    public ResponseEntity<InputStreamResource> streamVideo(@PathVariable Long id, 
                                                        @RequestHeader HttpHeaders headers) throws IOException {
        Movie movie = movieService.getMovie(id);
        if (movie == null) {
            log.error("Movie not found: {}", id);
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }

        File videoFile = findVideoFile(movie);
        if (videoFile == null || !videoFile.exists() || !videoFile.canRead()) {
            log.error("Video file not found or not readable for movie: {} (path: {})", movie.getTitle(), movie.getLocalPath());
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }

        log.info("Streaming video: {} from {}", movie.getTitle(), videoFile.getAbsolutePath());
        
        long contentLength = videoFile.length();
        
        // Determine content type based on file extension
        String fileName = videoFile.getName().toLowerCase();
        MediaType mediaType = determineMediaType(fileName);
        
        // Handle HTTP Range requests properly for seeking support
        HttpRange rangeHeader = headers.getRange().isEmpty() ? null : headers.getRange().get(0);
        
        if (rangeHeader != null) {
            // Client requested a specific range - handle it properly for seeking
            long start = rangeHeader.getRangeStart(contentLength);
            long end = Math.min(rangeHeader.getRangeEnd(contentLength), contentLength - 1);
            long rangeLength = end - start + 1;
            
            // Create an input stream that starts from the requested position
            FileInputStream fis = new FileInputStream(videoFile);
            fis.skip(start);
            
            InputStreamResource resource = new InputStreamResource(new BufferedInputStream(fis)) {
                @Override
                public long contentLength() {
                    return rangeLength;
                }
            };
            
            HttpHeaders responseHeaders = new HttpHeaders();
            responseHeaders.setContentType(mediaType);
            responseHeaders.setContentLength(rangeLength);
            responseHeaders.set("Content-Range", "bytes " + start + "-" + end + "/" + contentLength);
            responseHeaders.set("Accept-Ranges", "bytes");
            
            return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                    .headers(responseHeaders)
                    .body(resource);
        } else {
            // No range requested - stream the whole video
            Resource video = new FileSystemResource(videoFile);
            
            return ResponseEntity.ok()
                    .contentType(mediaType)
                    .contentLength(contentLength)
                    .header("Accept-Ranges", "bytes")
                    .body(new InputStreamResource(new FileInputStream(videoFile)));
        }
    }

    /**
     * Alternative endpoint for direct file download/streaming without Range support.
     * Useful for players that don't support Range requests.
     */
    @GetMapping("/file/{id}")
    public ResponseEntity<Resource> getVideoFile(@PathVariable Long id) throws IOException {
        Movie movie = movieService.getMovie(id);
        if (movie == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }

        File videoFile = findVideoFile(movie);
        if (videoFile == null || !videoFile.exists() || !videoFile.canRead()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }

        String fileName = videoFile.getName();
        MediaType mediaType = determineMediaType(fileName.toLowerCase());
        
        Resource video = new FileSystemResource(videoFile);
        
        return ResponseEntity.ok()
                .contentType(mediaType)
                .contentLength(videoFile.length())
                .header("Content-Disposition", "inline; filename=\"" + fileName + "\"")
                .body(video);
    }

    /**
     * Get video info including supported formats and capabilities.
     */
    @GetMapping("/video/{id}/info")
    public Map<String, Object> getVideoInfo(@PathVariable Long id) {
        Movie movie = movieService.getMovie(id);
        if (movie == null) {
            return Map.of("exists", false, "error", "Movie not found");
        }

        File videoFile = findVideoFile(movie);
        if (videoFile == null || !videoFile.exists()) {
            return Map.of(
                "exists", false, 
                "error", "Video file not found",
                "storedPath", movie.getLocalPath() != null ? movie.getLocalPath() : "null"
            );
        }

        String fileName = videoFile.getName().toLowerCase();
        
        return Map.of(
            "exists", true,
            "size", videoFile.length(),
            "filename", videoFile.getName(),
            "format", getFormatFromFilename(fileName),
            "mimeType", determineMediaType(fileName).toString(),
            "path", videoFile.getAbsolutePath()
        );
    }

    private MediaType determineMediaType(String fileName) {
        if (fileName.endsWith(".mp4") || fileName.endsWith(".m4v")) {
            return MediaType.parseMediaType("video/mp4");
        } else if (fileName.endsWith(".mkv")) {
            return MediaType.parseMediaType("video/x-matroska");
        } else if (fileName.endsWith(".webm")) {
            return MediaType.parseMediaType("video/webm");
        } else if (fileName.endsWith(".avi")) {
            return MediaType.parseMediaType("video/x-msvideo");
        } else if (fileName.endsWith(".mov")) {
            return MediaType.parseMediaType("video/quicktime");
        } else if (fileName.endsWith(".wmv")) {
            return MediaType.parseMediaType("video/x-ms-wmv");
        } else if (fileName.endsWith(".flv")) {
            return MediaType.parseMediaType("video/x-flv");
        }
        return MediaType.APPLICATION_OCTET_STREAM;
    }

    private String getFormatFromFilename(String fileName) {
        if (fileName.endsWith(".mp4") || fileName.endsWith(".m4v")) return "mp4";
        if (fileName.endsWith(".mkv")) return "mkv";
        if (fileName.endsWith(".webm")) return "webm";
        if (fileName.endsWith(".avi")) return "avi";
        if (fileName.endsWith(".mov")) return "mov";
        if (fileName.endsWith(".wmv")) return "wmv";
        if (fileName.endsWith(".flv")) return "flv";
        return "unknown";
    }
}
