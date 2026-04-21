package com.stream.marcellix.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.stream.marcellix.config.MarcellixProperties;
import com.stream.marcellix.model.Movie;
import com.stream.marcellix.model.MovieStatus;
import com.stream.marcellix.repository.MovieRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Optional;

@Service
@Slf4j
@RequiredArgsConstructor
public class ScraperService {

    private final MovieRepository movieRepository;
    private final MarcellixProperties properties;
    private final RestTemplate restTemplate;

    public void scrapeAll() {
        log.info("Starting movie scraping from all sources...");
        
        // Scrape from all enabled sources
        if (properties.getScraper().isYtsEnabled()) {
            retryAction(() -> scrapeYts(), "YTS");
        }
        if (properties.getScraper().isJackettEnabled()) {
            retryAction(() -> scrapeJackett(), "Jackett");
        }
        if (properties.getScraper().isPublicDomainEnabled()) {
            retryAction(() -> scrapeArchiveOrg(), "Archive.org");
        }
        if (properties.getScraper().isX1337Enabled()) {
            retryAction(() -> scrape1337x(), "1337x");
        }
        if (properties.getScraper().isRarbgEnabled()) {
            retryAction(() -> scrapeRarbg(), "RARBG");
        }
        if (properties.getScraper().isLimeTorrentsEnabled()) {
            retryAction(() -> scrapeLimeTorrents(), "LimeTorrents");
        }
        if (properties.getScraper().isPirateBayEnabled()) {
            retryAction(() -> scrapePirateBay(), "The Pirate Bay");
        }
        if (properties.getScraper().getApifyToken() != null && !properties.getScraper().getApifyToken().isEmpty()) {
            retryAction(() -> scrapeApify(), "Apify");
        }
        
        log.info("Movie scraping completed from all sources");
    }

    private void retryAction(Runnable action, String sourceName) {
        int attempts = 0;
        while (attempts < 3) {
            try {
                action.run();
                return;
            } catch (Exception e) {
                attempts++;
                log.error("Error scraping {} (Attempt {}/3): {}", sourceName, attempts, e.getMessage());
                if (attempts < 3) {
                    try {
                        Thread.sleep(5000); // Wait 5s before retry
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }
    }

    private void scrapeYts() {
        // Try primary YTS URL first
        boolean success = scrapeYtsFromUrl(properties.getScraper().getYtsUrl());
        
        // If primary fails, try alternative YTS URL
        if (!success) {
            String altUrl = properties.getScraper().getYtsUrlAlt();
            if (altUrl != null && !altUrl.isEmpty()) {
                log.info("Primary YTS failed, trying alternative: {}", altUrl);
                scrapeYtsFromUrl(altUrl);
            }
        }
    }
    
    private boolean scrapeYtsFromUrl(String baseUrl) {
        try {
            log.info("Scraping YTS from: {}", baseUrl);
            String url = baseUrl + "?limit=50&sort_by=date_added&order_by=desc";
            JsonNode response = restTemplate.getForObject(url, JsonNode.class);
            if (response != null && response.has("data") && response.get("data").has("movies")) {
                JsonNode movies = response.get("data").get("movies");
                for (JsonNode m : movies) {
                    String imdbId = m.get("imdb_code").asText();
                    String title = m.get("title").asText();
                    int year = m.get("year").asInt();
                    String poster = m.has("medium_cover_image") ? m.get("medium_cover_image").asText() : null;

                    if (m.has("torrents")) {
                        for (JsonNode t : m.get("torrents")) {
                            String quality = t.get("quality").asText();
                            long sizeBytes = t.get("size_bytes").asLong();
                            double sizeGb = sizeBytes / (1024.0 * 1024.0 * 1024.0);
                            String magnet = t.get("url").asText();

                            if (isValid(sizeGb, quality)) {
                                saveMovie(title, year, imdbId, magnet, sizeGb, quality, poster);
                            }
                        }
                    }
                }
                log.info("YTS scraping completed successfully");
                return true;
            }
        } catch (Exception e) {
            log.error("Error scraping YTS from {}: {}", baseUrl, e.getMessage());
        }
        return false;
    }

    private void scrapeJackett() {
        try {
            log.info("Scraping Jackett...");
            // Jackett Torznab API - search for recent movies
            String url = String.format("%s/api/v2.0/indexers/all/results/torznab/api?apikey=%s&t=search&cat=2000&sort=created&order=desc",
                    properties.getScraper().getJackettUrl(), properties.getScraper().getJackettApiKey());
            
            log.debug("Jackett URL: {}", url);
            
            String xml = restTemplate.getForObject(url, String.class);
            Document doc = Jsoup.parse(xml, "", org.jsoup.parser.Parser.xmlParser());
            Elements items = doc.select("item");
            
            log.info("Jackett returned {} total items", items.size());

            int savedCount = 0;
            for (Element item : items) {
                try {
                    String title = item.select("title").text();
                    if (title.isEmpty()) continue;
                    
                    String magnet = item.select("link").text();
                    if (magnet.isEmpty()) magnet = item.select("enclosure").attr("url");
                    
                    // Skip if no valid link
                    if (!magnet.contains("magnet:") && !magnet.endsWith(".torrent")) continue;
                
                    long sizeBytes = 0;
                    try {
                        String sizeStr = item.select("enclosure").attr("length");
                        if (sizeStr != null && !sizeStr.isEmpty()) {
                            sizeBytes = Long.parseLong(sizeStr);
                        }
                    } catch (Exception e) { /* ignore */ }
                    double sizeGb = sizeBytes / (1024.0 * 1024.0 * 1024.0);
                    
                    // Get IMDB ID
                    String imdbId = null;
                    Elements attrs = item.select("torznab|attr");
                    for (Element attr : attrs) {
                        if ("imdb".equals(attr.attr("name"))) {
                            imdbId = "tt" + attr.attr("value");
                            break;
                        }
                    }

                    // Save movie if valid size
                    if (isValid(sizeGb, title)) {
                        saveMovie(title, 0, imdbId, magnet, sizeGb, detectQuality(title), null);
                        savedCount++;
                    }
                } catch (Exception e) {
                    log.debug("Error parsing Jackett item: {}", e.getMessage());
                }
            }
            log.info("Jackett scraping completed - saved {} movies", savedCount);
        } catch (Exception e) {
            log.error("Error scraping Jackett: {}", e.getMessage());
        }
    }

    private void scrapeArchiveOrg() {
        try {
            log.info("Scraping Archive.org for public domain movies...");
            // Search for recent movies in Archive.org
            String searchUrl = "https://archive.org/advancedsearch.php?q=movies+collection:feature_films+media_type:movies&fl[]=identifier&fl[]=title&fl[]=downloads&sort[]=downloads desc&sort[]=date desc&rows=50&output=json";
            
            JsonNode response = restTemplate.getForObject(searchUrl, JsonNode.class);
            if (response != null && response.has("response") && response.get("response").has("docs")) {
                JsonNode docs = response.get("response").get("docs");
                for (JsonNode doc : docs) {
                    String identifier = doc.get("identifier").asText();
                    String title = doc.get("title").asText();
                    
                    // Get torrent/magnet link from the movie page
                    try {
                        String movieUrl = "https://archive.org/metadata/" + identifier;
                        JsonNode metadata = restTemplate.getForObject(movieUrl, JsonNode.class);
                        
                        if (metadata != null && metadata.has("files")) {
                            JsonNode files = metadata.get("files");
                            for (JsonNode file : files) {
                                String fileName = file.has("name") ? file.get("name").asText("") : "";
                                if (fileName.endsWith(".torrent")) {
                                    String torrentUrl = "https://archive.org/download/" + identifier + "/" + fileName;
                                    double sizeGb = file.has("size") ? file.get("size").asDouble() / (1024 * 1024 * 1024) : 2.0;
                                    if (isValid(sizeGb, title)) {
                                        saveMovie(title, 0, "ARCH_" + identifier, torrentUrl, sizeGb, detectQuality(title), 
                                            "https://archive.org/services/img/" + identifier);
                                    }
                                }
                            }
                        }
                    } catch (Exception e) {
                        log.debug("Error getting metadata for {}: {}", identifier, e.getMessage());
                    }
                }
            }
            log.info("Archive.org scraping completed");
        } catch (Exception e) {
            log.error("Error scraping Archive.org: {}", e.getMessage());
        }
    }

    private void scrape1337x() {
        try {
            log.info("Scraping 1337x...");
            // 1337x doesn't have an official API, we'll use their RSS or scrape the site
            // Using 1337x.to popular movies RSS
            String rssUrl = "https://1337x.to/categories/1";
            
            Document doc = Jsoup.connect(rssUrl)
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .timeout(30000)
                    .get();
            
            Elements rows = doc.select("table tbody tr");
            for (Element row : rows) {
                try {
                    Element link = row.select("a[href*=/torrent/]").first();
                    if (link == null) continue;
                    
                    String title = link.text();
                    String detailUrl = "https://1337x.to" + link.attr("href");
                    
                    // Get the torrent details page
                    Document detailDoc = Jsoup.connect(detailUrl)
                            .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                            .timeout(30000)
                            .get();
                    
                    String magnet = detailDoc.select("a[href^=magnet:]").attr("href");
                    if (magnet.isEmpty()) continue;
                    
                    String sizeText = detailDoc.select("span:contains(Size)").text();
                    double sizeGb = parseSize(sizeText);
                    
                    String imdbLink = detailDoc.select("a[href*://www.imdb.com/title/]").attr("href");
                    String imdbId = extractImdbId(imdbLink);
                    
                    if (imdbId != null && isValid(sizeGb, title)) {
                        saveMovie(title, 0, imdbId, magnet, sizeGb, detectQuality(title), null);
                    }
                } catch (Exception e) {
                    log.debug("Error parsing 1337x row: {}", e.getMessage());
                }
            }
            log.info("1337x scraping completed");
        } catch (Exception e) {
            log.error("Error scraping 1337x: {}", e.getMessage());
        }
    }

    private void scrapeRarbg() {
        try {
            log.info("Scraping RARBG...");
            // RARBG has a proxy/torrent API
            String url = "https://rarbgproxy.org/torrents.php?search=&category=movies";
            
            Document doc = Jsoup.connect(url)
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .timeout(30000)
                    .get();
            
            Elements rows = doc.select("table.lista table.lista");
            for (Element row : rows) {
                try {
                    Element link = row.select("a[href*=/torrent/]").first();
                    if (link == null) continue;
                    
                    String title = link.text();
                    if (title.isEmpty()) continue;
                    
                    // Try to find magnet link
                    Element magnetLink = row.select("a[href^=magnet:]").first();
                    if (magnetLink == null) continue;
                    
                    String magnet = magnetLink.attr("href");
                    String sizeText = row.select("td:contains(-)").text();
                    double sizeGb = parseSize(sizeText);
                    
                    String imdbLink = row.select("a[href*://www.imdb.com/title/]").attr("href");
                    String imdbId = extractImdbId(imdbLink);
                    
                    if (imdbId == null) imdbId = "RARBG_" + title.hashCode();
                    
                    if (isValid(sizeGb, title)) {
                        saveMovie(title, 0, imdbId, magnet, sizeGb, detectQuality(title), null);
                    }
                } catch (Exception e) {
                    log.debug("Error parsing RARBG row: {}", e.getMessage());
                }
            }
            log.info("RARBG scraping completed");
        } catch (Exception e) {
            log.error("Error scraping RARBG: {}", e.getMessage());
        }
    }

    private void scrapeLimeTorrents() {
        try {
            log.info("Scraping LimeTorrents...");
            // Using LimeTorrents proxy/API
            String url = "https://limetorrents.nfohub.com/browse-torrents/Recent";
            
            Document doc = Jsoup.connect(url)
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .timeout(30000)
                    .get();
            
            Elements rows = doc.select("table.torrenttable tbody tr");
            for (Element row : rows) {
                try {
                    Element link = row.select("a[href*=/torrent/]").first();
                    if (link == null) continue;
                    
                    String title = link.text();
                    if (title.isEmpty() || !title.toLowerCase().contains("movie") && !title.toLowerCase().contains("2024") 
                        && !title.toLowerCase().contains("2025") && !title.toLowerCase().contains("2023")) {
                        continue; // Focus on recent movies
                    }
                    
                    // Get the detail page for magnet
                    String detailUrl = "https://limetorrents.nfohub.com" + link.attr("href");
                    Document detailDoc = Jsoup.connect(detailUrl)
                            .userAgent("Mozilla/5.0")
                            .timeout(30000)
                            .get();
                    
                    String magnet = detailDoc.select("a[href^=magnet:]").attr("href");
                    if (magnet.isEmpty()) continue;
                    
                    String sizeText = detailDoc.select("span:contains(Size)").text();
                    double sizeGb = parseSize(sizeText);
                    
                    if (isValid(sizeGb, title)) {
                        saveMovie(title, 0, "LIME_" + title.hashCode(), magnet, sizeGb, detectQuality(title), null);
                    }
                } catch (Exception e) {
                    log.debug("Error parsing LimeTorrents row: {}", e.getMessage());
                }
            }
            log.info("LimeTorrents scraping completed");
        } catch (Exception e) {
            log.error("Error scraping LimeTorrents: {}", e.getMessage());
        }
    }

    private void scrapePirateBay() {
        try {
            log.info("Scraping The Pirate Bay...");
            // Using The Pirate Bay
            String url = "https://thepiratebay.org/recent/205/"; // Movies category
            
            Document doc = Jsoup.connect(url)
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .timeout(30000)
                    .get();
            
            Elements rows = doc.select("table#searchResult tbody tr");
            for (Element row : rows) {
                try {
                    Element link = row.select("a[href^=magnet:]").first();
                    if (link == null) continue;
                    
                    String magnet = link.attr("href");
                    String title = row.select("div.detName a").text();
                    if (title.isEmpty()) continue;
                    
                    String sizeText = row.select("td:contains(-)").text();
                    double sizeGb = parseSize(sizeText);
                    
                    // Extract IMDB from description if available
                    String desc = row.select("font.detDesc").text();
                    String imdbId = extractImdbId(desc);
                    if (imdbId == null) imdbId = "TPB_" + title.hashCode();
                    
                    if (isValid(sizeGb, title)) {
                        saveMovie(title, 0, imdbId, magnet, sizeGb, detectQuality(title), null);
                    }
                } catch (Exception e) {
                    log.debug("Error parsing Pirate Bay row: {}", e.getMessage());
                }
            }
            log.info("The Pirate Bay scraping completed");
        } catch (Exception e) {
            log.error("Error scraping The Pirate Bay: {}", e.getMessage());
        }
    }

    private void scrapeApify() {
        try {
            log.info("Scraping via TMDB + Jackett...");
            String token = properties.getScraper().getApifyToken();
            
            // Using TMDB to find popular movies first
            String tmdbApiKey = properties.getScraper().getTmdbApiKey();
            if (tmdbApiKey == null || tmdbApiKey.isEmpty()) {
                log.warn("TMDB API key not configured, skipping TMDB search");
                return;
            }
            
            String tmdbUrl = "https://api.themoviedb.org/3/movie/popular?api_key=" + tmdbApiKey + "&language=en-US&page=1";
            
            JsonNode tmdbResponse = restTemplate.getForObject(tmdbUrl, JsonNode.class);
            
            // Check if TMDB response is valid
            if (tmdbResponse == null || tmdbResponse.has("success") == false || 
                (tmdbResponse.has("success") && tmdbResponse.get("success").asBoolean() == false)) {
                log.warn("TMDB API key is invalid or expired. Please update in configuration.");
                return;
            }
            if (tmdbResponse != null && tmdbResponse.has("results")) {
                JsonNode movies = tmdbResponse.get("results");
                Set<String> processedTitles = new HashSet<>();
                
                for (JsonNode m : movies) {
                    String title = m.get("title").asText();
                    String overview = m.get("overview").asText();
                    int year = m.get("release_date").asText().isEmpty() ? 0 : 
                        Integer.parseInt(m.get("release_date").asText().substring(0, 4));
                    
                    // Skip if already processed
                    if (processedTitles.contains(title.toLowerCase())) continue;
                    processedTitles.add(title.toLowerCase());
                    
                    // Get OMDB details for torrent info
                    String imdbId = m.get("imdb_id").asText();
                    if (imdbId.isEmpty()) {
                        // Try to search by title
                        imdbId = searchOmdb(title, year);
                    }
                    
                    if (!imdbId.isEmpty()) {
                        // We have IMDB ID, now search for torrent
                        // Use Jackett or YTS for this specific movie
                        searchMovieTorrents(title, imdbId, year);
                    }
                }
            }
            log.info("TMDB + Jackett search completed");
        } catch (Exception e) {
            log.error("Error scraping TMDB: {}", e.getMessage());
        }
    }
    
    private String searchOmdb(String title, int year) {
        try {
            String omdbUrl = "http://www.omdbapi.com/?t=" + title.replace(" ", "+") + 
                    "&apikey=" + properties.getScraper().getOmdbApiKey() + 
                    (year > 0 ? "&y=" + year : "");
            
            JsonNode omdbResponse = restTemplate.getForObject(omdbUrl, JsonNode.class);
            if (omdbResponse != null && "True".equals(omdbResponse.get("Response").asText())) {
                return omdbResponse.get("imdbID").asText();
            }
        } catch (Exception e) {
            log.debug("OMDB search failed for {}: {}", title, e.getMessage());
        }
        return "";
    }
    
    private void searchMovieTorrents(String title, String imdbId, int year) {
        // Search Jackett for this specific movie
        try {
            String searchUrl = String.format("%s/api/v2.0/indexers/all/results/torznab/api?apikey=%s&t=search&q=%s",
                    properties.getScraper().getJackettUrl(), 
                    properties.getScraper().getJackettApiKey(),
                    title.replace(" ", "+"));
            
            String xml = restTemplate.getForObject(searchUrl, String.class);
            Document doc = Jsoup.parse(xml, "", org.jsoup.parser.Parser.xmlParser());
            Elements items = doc.select("item");

            for (Element item : items) {
                String itemTitle = item.select("title").text();
                String magnet = item.select("link").text();
                if (magnet.isEmpty()) magnet = item.select("enclosure").attr("url");
                
                if (!magnet.contains("magnet:")) continue;
                
                long sizeBytes = Long.parseLong(item.select("enclosure").attr("length").isEmpty() ? "0" : item.select("enclosure").attr("length"));
                double sizeGb = sizeBytes / (1024.0 * 1024.0 * 1024.0);
                
                if (isValid(sizeGb, itemTitle)) {
                    saveMovie(title, year, imdbId, magnet, sizeGb, detectQuality(itemTitle), null);
                }
            }
        } catch (Exception e) {
            log.debug("Error searching torrents for {}: {}", title, e.getMessage());
        }
    }

    private boolean isValid(double sizeGb, String info) {
        if (sizeGb < 0.5 || sizeGb > 50.0) return false;
        String lower = info.toLowerCase();
        return lower.contains("720p") || lower.contains("1080p") || lower.contains("2160p") || 
               lower.contains("4k") || lower.contains("uhd") || lower.contains("bluray") || lower.contains("blu-ray");
    }

    private String detectQuality(String title) {
        String lower = title.toLowerCase();
        if (lower.contains("2160p") || lower.contains("4k") || lower.contains("uhd")) return "4K";
        if (lower.contains("1080p") || lower.contains("bluray") || lower.contains("blu-ray")) return "1080p";
        if (lower.contains("720p")) return "720p";
        return "720p"; // Default
    }
    
    private double parseSize(String sizeText) {
        try {
            sizeText = sizeText.toLowerCase().replace("size", "").trim();
            if (sizeText.contains("gb")) {
                return Double.parseDouble(sizeText.replace("gb", "").trim());
            } else if (sizeText.contains("mb")) {
                return Double.parseDouble(sizeText.replace("mb", "").trim()) / 1024;
            }
        } catch (Exception e) {
            // Ignore
        }
        return 2.0; // Default
    }
    
    private String extractImdbId(String url) {
        if (url == null || url.isEmpty()) return null;
        // Extract IMDB ID from URL like https://www.imdb.com/title/tt1234567/
        if (url.contains("/title/")) {
            String part = url.substring(url.indexOf("/title/") + 7);
            if (part.endsWith("/")) part = part.substring(0, part.length() - 1);
            if (part.startsWith("tt")) return part;
        }
        return null;
    }

    private void saveMovie(String title, int year, String imdbId, String magnet, double sizeGb, String quality, String poster) {
        // Validate we have a valid magnet/torrent link
        if (magnet == null || magnet.isEmpty()) {
            log.debug("Skipping {} - no magnet/torrent link", title);
            return;
        }
        
        // Check if it's a valid magnet, torrent URL, or download link
        boolean isValidLink = magnet.startsWith("magnet:") || 
                             magnet.contains("torrent/download") ||
                             magnet.contains("/torrent/") ||
                             magnet.contains("tracker=") ||
                             magnet.endsWith(".torrent") ||
                             magnet.contains("yts.") ||
                             magnet.contains("yts.mx") ||
                             magnet.contains("yts.am");
        
        if (!isValidLink) {
            log.debug("Skipping {} - invalid link: {}", title, magnet.substring(0, Math.min(50, magnet.length())));
            return;
        }
        
        // Generate unique ID if IMDB is not available
        if (imdbId == null || imdbId.isEmpty()) {
            imdbId = "MOVIE_" + title.hashCode();
        }
        
        Optional<Movie> existing = movieRepository.findByImdbId(imdbId);
        if (existing.isEmpty()) {
            Movie movie = Movie.builder()
                    .title(title)
                    .year(year)
                    .imdbId(imdbId)
                    .magnetLink(magnet)
                    .fileSizeGb(sizeGb)
                    .quality(quality)
                    .status(MovieStatus.PENDING)
                    .dateFound(LocalDateTime.now())
                    .downloadAttempts(0)
                    .posterUrl(poster)
                    .build();
            movieRepository.save(movie);
            log.info("New movie saved: {} ({}) - Quality: {}", title, quality, imdbId);
        } else {
            log.debug("Movie already exists: {}", title);
        }
    }
}
