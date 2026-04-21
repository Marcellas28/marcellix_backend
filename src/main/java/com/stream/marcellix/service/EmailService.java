package com.stream.marcellix.service;

import com.stream.marcellix.model.Movie;
import com.stream.marcellix.model.MovieStatus;
import com.stream.marcellix.repository.MovieRepository;
import jakarta.mail.*;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.search.FlagTerm;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@Slf4j
@RequiredArgsConstructor
public class EmailService {

    private final JavaMailSender mailSender;
    private final MovieRepository movieRepository;
    private final com.stream.marcellix.config.MarcellixProperties properties;

    public void sendDailyDigest() {
        List<Movie> pending = movieRepository.findByStatus(MovieStatus.PENDING);
        if (pending.isEmpty()) {
            log.info("No pending movies for daily digest.");
            return;
        }

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true);
            helper.setFrom(properties.getEmail().getFromAddress());
            helper.setTo(properties.getEmail().getAlertRecipient());
            helper.setSubject("Marcellix: Pending Movies Digest - " + LocalDateTime.now().toLocalDate());

            StringBuilder html = new StringBuilder();
            html.append("<h2>Pending Movies</h2>");
            html.append("<table border='1' cellpadding='10' style='border-collapse: collapse;'>");
            html.append("<tr><th>ID</th><th>Title</th><th>Year</th><th>Size</th><th>Quality</th><th>IMDB</th></tr>");

            for (Movie m : pending) {
                html.append("<tr>")
                        .append("<td>").append(m.getId()).append("</td>")
                        .append("<td>").append(m.getTitle()).append("</td>")
                        .append("<td>").append(m.getYear()).append("</td>")
                        .append("<td>").append(String.format("%.2f GB", m.getFileSizeGb())).append("</td>")
                        .append("<td>").append(m.getQuality()).append("</td>")
                        .append("<td><a href='https://www.imdb.com/title/").append(m.getImdbId()).append("'>Link</a></td>")
                        .append("</tr>");
            }
            html.append("</table>");
            html.append("<p>Reply with: <b>APPROVE [ID]</b> or <b>REJECT [ID]</b> or <b>APPROVE ALL</b></p>");

            helper.setText(html.toString(), true);
            mailSender.send(message);
            log.info("Daily digest sent to {}", properties.getEmail().getAlertRecipient());
        } catch (Exception e) {
            log.error("Failed to send daily digest", e);
        }
    }

    public void pollForReplies() {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        props.put("mail.imaps.host", "imap.gmail.com");
        props.put("mail.imaps.port", "993");

        try {
            Session session = Session.getDefaultInstance(props, null);
            Store store = session.getStore("imaps");
            store.connect("imap.gmail.com", 
                          properties.getEmail().getUsername(), 
                          properties.getEmail().getPassword());

            Folder inbox = store.getFolder("INBOX");
            inbox.open(Folder.READ_WRITE);

            // Only fetch recent emails (last 10) to avoid processing old emails
            int messageCount = inbox.getMessageCount();
            int start = Math.max(1, messageCount - 10);
            Message[] recentMessages = inbox.getMessages(start, messageCount);
            
            int processedCount = 0;
            for (Message msg : recentMessages) {
                try {
                    String content = getTextFromMessage(msg);
                    String upperContent = content.toUpperCase();
                    
                    // Only process emails containing APPROVE or REJECT commands
                    if (upperContent.contains("APPROVE") || upperContent.contains("REJECT")) {
                        String subject = msg.getSubject() != null ? msg.getSubject() : "No Subject";
                        log.info("Processing reply email: {}", subject);
                        parseCommand(upperContent);
                        msg.setFlag(Flags.Flag.SEEN, true);
                        processedCount++;
                    }
                } catch (Exception e) {
                    log.error("Error processing email: {}", e.getMessage());
                }
            }
            
            if (processedCount > 0) {
                log.info("Processed {} APPROVE/REJECT email(s)", processedCount);
            }

            inbox.close(true);
            store.close();
        } catch (Exception e) {
            log.error("Error polling for email replies", e);
        }
    }

    private String getTextFromMessage(Message message) throws Exception {
        if (message.isMimeType("text/plain")) {
            return message.getContent().toString();
        } else if (message.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) message.getContent();
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart bodyPart = multipart.getBodyPart(i);
                if (bodyPart.isMimeType("text/plain")) {
                    return bodyPart.getContent().toString();
                }
            }
        }
        return "";
    }

    private void parseCommand(String content) {
        log.info("Parsing email command: {}", content);
        
        // Split content into lines and only process the first few lines (not quoted text)
        String[] lines = content.split("\\r?\\n");
        StringBuilder newContent = new StringBuilder();
        
        // Only take lines before the first "> " quoted line (gmail reply quoting)
        for (String line : lines) {
            if (line.startsWith("> ")) break;
            newContent.append(line).append("\\n");
        }
        String plainContent = newContent.toString().toUpperCase();
        
        log.info("Processing only new content (before quoted reply): {}", plainContent);
        
        // Check for APPROVE ALL
        if (plainContent.contains("APPROVE ALL")) {
            List<Movie> pending = movieRepository.findByStatus(MovieStatus.PENDING);
            pending.forEach(m -> updateStatus(m, MovieStatus.APPROVED));
            return;
        }
        
        // Process specific APPROVE commands (only from new content, not quoted)
        List<Movie> approvedMovies = processRegexReturnList(plainContent, "APPROVE (\\d+)", MovieStatus.APPROVED);
        List<Movie> rejectedMovies = processRegexReturnList(plainContent, "REJECT (\\d+)", MovieStatus.REJECTED);
        
        log.info("Found approved: {}, rejected: {}", 
            approvedMovies.stream().map(m -> m.getId().toString()).reduce((a,b) -> a+","+b).orElse("none"),
            rejectedMovies.stream().map(m -> m.getId().toString()).reduce((a,b) -> a+","+b).orElse("none"));
        
        // If only specific IDs were approved, reject all other pending movies
        if (!approvedMovies.isEmpty() || !rejectedMovies.isEmpty()) {
            List<Movie> pending = movieRepository.findByStatus(MovieStatus.PENDING);
            for (Movie m : pending) {
                boolean wasApproved = approvedMovies.stream().anyMatch(a -> a.getId().equals(m.getId()));
                boolean wasRejected = rejectedMovies.stream().anyMatch(r -> r.getId().equals(m.getId()));
                if (!wasApproved && !wasRejected) {
                    updateStatus(m, MovieStatus.REJECTED);
                    log.info("Movie {} auto-rejected (not mentioned in reply)", m.getTitle());
                }
            }
        }
    }

    private List<Movie> processRegexReturnList(String content, String regex, MovieStatus status) {
        List<Movie> result = new java.util.ArrayList<>();
        Pattern pattern = Pattern.compile(regex);
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            try {
                Long id = Long.parseLong(matcher.group(1));
                final Long movieId = id;
                movieRepository.findById(id).ifPresent(m -> {
                    updateStatus(m, status);
                    result.add(m);
                });
            } catch (NumberFormatException e) {
                log.warn("Invalid movie ID format: {}", matcher.group(1));
            }
        }
        return result;
    }

    private void processRegex(String content, String regex, MovieStatus status) {
        Pattern pattern = Pattern.compile(regex);
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            Long id = Long.parseLong(matcher.group(1));
            movieRepository.findById(id).ifPresent(m -> updateStatus(m, status));
        }
    }

    private void updateStatus(Movie m, MovieStatus status) {
        m.setStatus(status);
        m.setDateApproved(status == MovieStatus.APPROVED ? LocalDateTime.now() : null);
        movieRepository.save(m);
        log.info("Movie {} marked as {}", m.getTitle(), status);
    }

    public void sendAlert(String subject, String body) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true);
            helper.setFrom(properties.getEmail().getFromAddress());
            helper.setTo(properties.getEmail().getAlertRecipient());
            helper.setSubject("CRITICAL ALERT: " + subject);
            helper.setText(body);
            mailSender.send(message);
        } catch (Exception e) {
            log.error("Failed to send alert email", e);
        }
    }
}
