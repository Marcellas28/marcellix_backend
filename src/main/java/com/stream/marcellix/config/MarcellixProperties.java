package com.stream.marcellix.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "marcellix")
@Data
public class MarcellixProperties {
    private Storage storage = new Storage();
    private Qbittorrent qbittorrent = new Qbittorrent();
    private Scraper scraper = new Scraper();
    private Email email = new Email();
    private Transcode transcode = new Transcode();

    @Data
    public static class Transcode {
        private boolean enabled = false;
    }

    @Data
    public static class Storage {
        private String rootPath;
        private String moviesPath;
        private String logsPath;
    }

    @Data
    public static class Qbittorrent {
        private String url;
        private String username;
        private String password;
    }

    @Data
    public static class Scraper {
        private String ytsUrl = "https://yts.mx/api/v2/list_movies.json";
        private String ytsUrlAlt = "https://yts.am/api/v2/list_movies.json";
        private boolean ytsEnabled = true;
        private String jackettUrl;
        private String jackettApiKey;
        private boolean jackettEnabled = true;
        private String publicDomainTorrentsRss;
        private boolean publicDomainEnabled = true;
        private String x1337Url;
        private boolean x1337Enabled = true;
        private String rarbgUrl = "https://www2.rarbggo.to/";
        private boolean rarbgEnabled = true;
        private String limeTorrentsUrl = "https://limetorrent.net/top100";
        private boolean limeTorrentsEnabled = true;
        private String pirateBayUrl = "https://thepiratebay.org";
        private boolean pirateBayEnabled = true;
        private String tmdbApiKey = "9a0a904cdb3e5db13355f1b59b0eefad";
        private String tmdbReadToken = "eyJhbGciOiJIUzI1NiJ9.eyJhdWQiOiI5YTBhOTA0Y2RiM2U1ZGIxMzM1NWYxYjU5YjBlZWZhZCIsIm5iZiI6MTc3NTg3NzUzNC4yNTYsInN1YiI6IjY5ZDliZDllYzhlNjE3MTNhODM3MjQ0MSIsInNjb3BlcyI6WyJhcGlfcmVhZCJdLCJ2ZXJzaW9uIjoxfQ.bJuOMmV8y76T3vo0Eywhia0VFB4Ian3LepQQpqZMDzc";
        private String omdbApiKey = "ab0e645f";
        private String apifyToken;
        private boolean apifyEnabled = true;
    }

    @Data
    public static class Email {
        private String digestCron;
        private Long pollIntervalMs;
        private String alertRecipient;
        private String username;
        private String password;
        private String fromAddress;
    }
}
