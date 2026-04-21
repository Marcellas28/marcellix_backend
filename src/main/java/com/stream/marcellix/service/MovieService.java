package com.stream.marcellix.service;

import com.stream.marcellix.model.Movie;
import com.stream.marcellix.model.MovieStatus;
import com.stream.marcellix.repository.MovieRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class MovieService {

    private final MovieRepository movieRepository;
    private final StorageService storageService;

    public Page<Movie> getMoviesByStatus(MovieStatus status, Pageable pageable) {
        return movieRepository.findByStatus(status, pageable);
    }

    public Page<Movie> searchMovies(String query, Pageable pageable) {
        return movieRepository.findByTitleContainingIgnoreCase(query, pageable);
    }

    public Movie getMovie(Long id) {
        return movieRepository.findById(id).orElseThrow(() -> new RuntimeException("Movie not found"));
    }

    public Map<String, Object> getStats() {
        Map<String, Object> stats = new HashMap<>();
        stats.put("totalMovies", movieRepository.count());
        stats.put("pendingCount", movieRepository.findByStatus(MovieStatus.PENDING).size());
        stats.put("completedCount", movieRepository.findByStatus(MovieStatus.COMPLETED).size());
        stats.put("freeDiskSpaceGb", storageService.getFreeSpaceGb());
        return stats;
    }
}
