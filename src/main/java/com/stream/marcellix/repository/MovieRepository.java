package com.stream.marcellix.repository;

import com.stream.marcellix.model.Movie;
import com.stream.marcellix.model.MovieStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface MovieRepository extends JpaRepository<Movie, Long> {
    Optional<Movie> findByImdbId(String imdbId);
    Optional<Movie> findByMagnetLink(String magnetLink);
    Page<Movie> findByStatus(MovieStatus status, Pageable pageable);
    List<Movie> findByStatus(MovieStatus status);
    Page<Movie> findByTitleContainingIgnoreCase(String title, Pageable pageable);
    List<Movie> findByDateFoundBeforeAndStatusNot(LocalDateTime date, MovieStatus status);
}
