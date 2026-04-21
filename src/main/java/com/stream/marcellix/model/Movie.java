package com.stream.marcellix.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "movies")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Movie {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String title;
    private Integer year;

    @Column(unique = true)
    private String imdbId;

    @Column(columnDefinition = "TEXT")
    private String magnetLink;

    private Double fileSizeGb;
    private String quality;

    @Enumerated(EnumType.STRING)
    private MovieStatus status;

    private String localPath;
    private LocalDateTime dateFound;
    private LocalDateTime dateApproved;
    private LocalDateTime dateDownloaded;
    private Integer downloadAttempts;
    private String lastError;
    private String posterUrl;
}
