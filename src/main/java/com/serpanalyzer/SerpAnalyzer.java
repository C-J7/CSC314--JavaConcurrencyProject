package com.serpanalyzer;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.chart.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import java.net.http.*;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public class SerpAnalyzer extends Application {

    // SHARED DATA 
    private final BlockingQueue<String> urlQueue = new LinkedBlockingQueue<>();
    private final ConcurrentHashMap<String, Integer> frequencyMap = new ConcurrentHashMap<>();
    private final List<SiteInfo> sites = Collections.synchronizedList(new ArrayList<>());
    private CountDownLatch latch;
    
    // UI Components
    private final TextArea logArea = new TextArea();
    private final TextArea resultsArea = new TextArea();
    private final TextArea narrativeSummary = new TextArea();
    private final Label summaryLabel = new Label("Summary: No analysis run yet");
    private final XYChart.Series<String, Number> chartData = new XYChart.Series<>();
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private volatile boolean isRunning = false;
    private volatile int processedPages = 0;
    private volatile String currentTaskName = "";
    private volatile boolean isFeatureTask = false;

    // CONFIGURATION
    private static final int THREAD_COUNT = 4;
    private static final String POISON_PILL = "STOP";
    private static final String API_KEY = loadApiKey(); // Ensure this environment variable is set before running
    private static final String CRIME_FILE = "crimes_reporting_links.txt";
    private static final String DEEP_FILE = "deep_learning_links.txt";
    

     private static String loadApiKey() {
    Properties props = new Properties();
    try (FileInputStream key = new FileInputStream("config.properties")) {
        props.load(key);
        return props.getProperty("api.key");
    } catch (IOException e) {
        System.err.println("Error loading config.properties: " + e.getMessage());
        return "Error getting Links, Please try Again.";
    }
}

    //Stopwords (they replace external NLP model)
    private static final Set<String> STOP_WORDS = Set.of(
        "the", "and", "of", "to", "a", "in", "is", "that", "for", "it", "as", "was", "with", "on", 
        "are", "by", "be", "this", "an", "at", "which", "or", "from", "can", "have", "not", "has", 
        "but", "all", "their", "we", "study", "paper", "research", "based", "system", "using", "data",
        "results", "proposed", "analysis", "approach", "model", "used", "more", "also", "between"
    );

    private static class SiteInfo {
        String title, description, link;
        Map<String, Integer> features = new HashMap<>();
        List<String> headers = new ArrayList<>();
    }

    public static void main(String[] args) { launch(args); }

    @Override
    public void start(Stage stage) {
        // UI Setup
        BorderPane root = new BorderPane();
        TabPane tabs = new TabPane();
        
        // Chart Tab
        BarChart<String, Number> barChart = new BarChart<>(new CategoryAxis(), new NumberAxis());
        barChart.getData().add(chartData);
        barChart.setAnimated(false); // Disable animation for real-time updates
        chartData.setName("Frequency");
        tabs.getTabs().add(new Tab("Visualization", barChart));

        // Results Tab
        VBox resultsBox = new VBox(10);
        resultsBox.setStyle("-fx-padding: 10;");
        summaryLabel.setStyle("-fx-font-weight: bold; -fx-font-size: 14;");
        
        // Narrative Summary
        Label narrativeLabel = new Label("Analysis Summary:");
        narrativeLabel.setStyle("-fx-font-weight: bold; -fx-font-size: 12;");
        narrativeSummary.setEditable(false);
        narrativeSummary.setWrapText(true);
        narrativeSummary.setPrefHeight(120);
        narrativeSummary.setStyle("-fx-font-size: 11;");
        narrativeSummary.setText("No analysis has been performed yet. Click a task button to start.");
        
        resultsArea.setEditable(false);
        resultsArea.setPrefHeight(350);
        resultsBox.getChildren().addAll(summaryLabel, narrativeLabel, narrativeSummary, new Label("Detailed Results:"), resultsArea);
        tabs.getTabs().add(new Tab("Results", resultsBox));

        // Controls
        VBox controls = new VBox(10);
        Button btnCrime = new Button("Task 1: Crime Reporting Papers Features");
        Button btnDeep = new Button("Task 2: Deep Learning Models Headers");
        Button btnStop = new Button("Stop Analysis");
        
        btnCrime.setOnAction(e -> startAnalysis("Crime Reporting Papers", true));
        btnDeep.setOnAction(e -> startAnalysis("Deep Learning Models", false));
        btnStop.setOnAction(e -> stopAnalysis());

        controls.getChildren().addAll(new Label("Controls"), btnCrime, btnDeep, btnStop, new Label("Log"), logArea);
        controls.setPrefWidth(250);
        controls.setStyle("-fx-padding: 10;");

        root.setCenter(tabs);
        root.setRight(controls);

        stage.setScene(new Scene(root, 1000, 600));
        stage.setTitle("Multithreaded SERP Analyzer");
        stage.show();
    }

    //  ANALYSIS 
    private void startAnalysis(String taskName, boolean isFeatureTask) {
        if (isRunning) return;
        isRunning = true;
        processedPages = 0;
        currentTaskName = taskName;
        this.isFeatureTask = isFeatureTask;
        
        // Reset UI and Data
        log("Starting Task: " + taskName);
        chartData.getData().clear();
        frequencyMap.clear();
        sites.clear();
        urlQueue.clear();
        resultsArea.clear();
        summaryLabel.setText("Summary: Analysis in progress...");
        narrativeSummary.setText("Analyzing " + taskName + " data...");

        // 1. Start Producer (SERP Fetcher)
        executor.submit(() -> produceUrls(taskName));

        // 2. Start Consumers (Workers Threads to process URLs)
        latch = new CountDownLatch(THREAD_COUNT);
        for (int i = 0; i < THREAD_COUNT; i++) {
            executor.submit(() -> consumeUrls(isFeatureTask));
        }

        // 3. Wait for all consumers to finish, then finalize
        executor.submit(() -> {
            try {
                latch.await();
                Platform.runLater(() -> {
                    isRunning = false;
                    
                    // Validate minimum requirement for crime reporting task
                    if (isFeatureTask && processedPages < 10) {
                        log("\n⚠ WARNING: Crime Reporting task processed only " + processedPages + 
                            " papers. Minimum 10 papers required.");
                    }
                    
                    log("\n✓ Analysis Complete!");
                    updateResults();
                    updateSummary();
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private void stopAnalysis() {
        isRunning = false;
        log("Stopping analysis...");
    }

    //  PRODUCER: FETCH FROM SERPER API AND WRITE TO FILE
    private void produceUrls(String topic) {
        try {
            log("Producer: Fetching results for " + topic + " from Serper API...");
            String query = topic.equals("Crime Reporting Papers") ? "crime reporting features" : "deep learning models headers";
            List<String> links = fetchLinksFromSerper(query);
            
            String fileName = topic.equals("Crime Reporting Papers") ? CRIME_FILE : DEEP_FILE;
            Path filePath = Paths.get(fileName);
            if (Files.exists(filePath)) {
                log("File " + fileName + " exists, replacing with new links...");
            }
            Files.write(filePath, links, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            log("Producer: Wrote " + links.size() + " links to " + fileName);
            
            // Now read from file and put into queue
            for (String link : links) {
                if (!isRunning) break;
                urlQueue.put(link);
                log("Producer: Queued " + link);
                Thread.sleep(500);
            }
            
            // Signal end of queue
            for (int i = 0; i < THREAD_COUNT; i++) urlQueue.put(POISON_PILL);
            
        } catch (Exception e) {
            log("Producer error: " + e.getMessage());
            Thread.currentThread().interrupt();
        }
    }
    
    private List<String> fetchLinksFromSerper(String query) throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        ObjectMapper mapper = new ObjectMapper();
        
        // Fetch 20 results to ensure at least 10 are successfully processed (accounting for failures)
        Map<String, Object> requestBody = Map.of("q", query, "num", 20);
        String jsonBody = mapper.writeValueAsString(requestBody);
        
        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("https://google.serper.dev/search"))
            .header("X-API-KEY", API_KEY)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
            .build();
        
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        JsonNode root = mapper.readTree(response.body());
        JsonNode organic = root.path("organic");
        
        List<String> links = new ArrayList<>();
        for (JsonNode result : organic) {
            String link = result.path("link").asText();
            if (!link.isEmpty()) links.add(link);
        }
        return links;
    }

    //CONSUMER: PROCESS PAGES 
    private void consumeUrls(boolean isFeatureExtraction) {
        try {
            while (isRunning) {
                String url = urlQueue.take();
                if (url.equals(POISON_PILL)) {
                    latch.countDown();
                    break;
                }

                log("Consumer: Processing " + url);
                
                // Process URL with error handling to prevent delays
                try {
                    processUrl(url, isFeatureExtraction);
                } catch (Exception e) {
                    // Log failure but continue to next URL without blocking summary
                    log("⚠ Failed to process " + url + ": " + e.getClass().getSimpleName() + " - " + e.getMessage());
                    // Continue to next URL instead of crashing
                }
                
                updateChart();
                updateResults();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log("Consumer interrupted: " + e.getMessage());
        } catch (Exception e) {
            log("Consumer fatal error: " + e.getMessage());
        } finally {
            latch.countDown();
        }
    }
    
    // Helper method to process a single URL with isolated error handling
    private void processUrl(String url, boolean isFeatureExtraction) throws IOException {
        // Set connection timeout to prevent indefinite delays (10 seconds)
        Document doc = Jsoup.connect(url)
            .timeout(10000)
            .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
            .get();
        
        SiteInfo site = new SiteInfo();
        site.title = doc.title();
        site.description = doc.select("meta[name=description]").attr("content");
        if (site.description.isEmpty()) {
            site.description = doc.select("p").first() != null ? doc.select("p").first().text() : "No description";
        }
        site.link = url;
        
        if (isFeatureExtraction) {
            extractDistinctiveFeatures(doc.body().text(), site.features);
        } else {
            extractSubHeadings(doc, site.headers);
        }
        
        sites.add(site);
        processedPages++;
        log("✓ Successfully processed " + url);
    }

    // DISTINCTIVE FEATURE EXTRACTION 
    private void extractDistinctiveFeatures(String text) {
        extractDistinctiveFeatures(text, frequencyMap);
    }
    
    private void extractDistinctiveFeatures(String text, Map<String, Integer> map) {
        // 1. Remove non-alphabetic chars
        String clean = text.replaceAll("[^a-zA-Z\\s]", "").toLowerCase();
        
        // 2. Tokenize
        String[] tokens = clean.split("\\s+");

        // 3. Filter and Count
        for (String token : tokens) {
            if (token.length() > 4 && !STOP_WORDS.contains(token)) {
                map.merge(token, 1, Integer::sum);
                frequencyMap.merge(token, 1, Integer::sum); // also global
            }
        }
    }

    //HEADER EXTRACTION 
    private void extractSubHeadings(Document doc) {
        extractSubHeadings(doc, null);
    }
    
    private void extractSubHeadings(Document doc, List<String> headers) {
        Elements hElements = doc.select("h1, h2, h3");
        for (Element h : hElements) {
            String text = h.text().replaceAll("[0-9.]", "").trim(); // Removes numbering
            if (text.length() > 3 && !text.equalsIgnoreCase("Contents")) {
                if (headers != null) headers.add(text);
                frequencyMap.merge(text, 1, Integer::sum);
            }
        }
    }

    // UI HELPERS 
    private void updateChart() {
        Platform.runLater(() -> {
            // Sort by Top 10 frequent terms
            List<Map.Entry<String, Integer>> top10 = frequencyMap.entrySet().stream()
                .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                .limit(10)
                .collect(Collectors.toList());

            chartData.getData().clear();
            for (Map.Entry<String, Integer> entry : top10) {
                chartData.getData().add(new XYChart.Data<>(entry.getKey(), entry.getValue()));
            }
        });
    }

    private void updateResults() {
        Platform.runLater(() -> {
            StringBuilder sb = new StringBuilder();
            for (SiteInfo site : sites) {
                sb.append("Title: ").append(site.title).append("\n");
                sb.append("Description: ").append(site.description).append("\n");
                sb.append("Link: ").append(site.link).append("\n");
                if (isFeatureTask) {
                    sb.append("Features: ");
                    site.features.entrySet().stream()
                        .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                        .limit(5)
                        .forEach(e -> sb.append(e.getKey()).append("(").append(e.getValue()).append(") "));
                    sb.append("\n");
                } else {
                    sb.append("Headers: ").append(String.join(", ", site.headers)).append("\n");
                }
                sb.append("\n");
            }
            
            //Also show global frequencies
            sb.append("Global Frequencies:\n");
            List<Map.Entry<String, Integer>> sortedResults = frequencyMap.entrySet().stream()
                .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                .collect(Collectors.toList());
            
            sb.append(String.format("%-50s %s\n", "Term/Header", "Frequency"));
            sb.append("-".repeat(70)).append("\n");
            
            for (Map.Entry<String, Integer> entry : sortedResults) {
                sb.append(String.format("%-50s %d\n", entry.getKey(), entry.getValue()));
            }
            
            resultsArea.setText(sb.toString());
        });
    }

    private void updateSummary() {
        Platform.runLater(() -> {
            int totalTerms = frequencyMap.size();
            int totalOccurrences = frequencyMap.values().stream().mapToInt(Integer::intValue).sum();
            
            List<Map.Entry<String, Integer>> top5 = frequencyMap.entrySet().stream()
                .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                .limit(5)
                .collect(Collectors.toList());
            
            String topTerm = !top5.isEmpty() ? top5.get(0).getKey() : "N/A";
            
            // Summary
            String summary = String.format(
                "Summary: Processed %d pages | Found %d unique terms | Total occurrences: %d | Top term: '%s'",
                processedPages, totalTerms, totalOccurrences, topTerm
            );
            summaryLabel.setText(summary);
            
            //Generate Summary
            StringBuilder narrative = new StringBuilder();
            
            if (isFeatureTask) {
                narrative.append("The analysis focused on extracting distinctive features from crime-related content. ");
                narrative.append(String.format("After processing %d Wikipedia pages, the system identified %d unique features ", 
                    processedPages, totalTerms));
                narrative.append(String.format("with a total of %d occurrences across all documents. ", totalOccurrences));
                
                if (!top5.isEmpty()) {
                    narrative.append("\n\nThe most prominent features discovered were: ");
                    for (int i = 0; i < Math.min(5, top5.size()); i++) {
                        narrative.append(String.format("'%s' (frequency: %d)", 
                            top5.get(i).getKey(), top5.get(i).getValue()));
                        if (i < Math.min(5, top5.size()) - 1) narrative.append(", ");
                    }
                    narrative.append(". These terms represent the core vocabulary and key concepts ");
                    narrative.append("associated with crime reporting systems, highlighting the technical and operational ");
                    narrative.append("terminology used in law enforcement and public safety domains.");
                }
            } else {
                narrative.append("The analysis examined deep learning literature by extracting section headers and subheadings. ");
                narrative.append(String.format("The system processed %d academic pages and identified %d unique headers, ", 
                    processedPages, totalTerms));
                narrative.append(String.format("appearing %d times in total across all sources. ", totalOccurrences));
                
                if (!top5.isEmpty()) {
                    narrative.append("\n\nThe most frequently occurring headers were: ");
                    for (int i = 0; i < Math.min(5, top5.size()); i++) {
                        narrative.append(String.format("'%s' (frequency: %d)", 
                            top5.get(i).getKey(), top5.get(i).getValue()));
                        if (i < Math.min(5, top5.size()) - 1) narrative.append(", ");
                    }
                    narrative.append(". These headers reveal the organizational structure of deep learning content and ");
                    narrative.append("indicate the primary topics and subtopics covered in neural network research, ");
                    narrative.append("including architectures, training methods, and application domains.");
                }
            }
            
            narrativeSummary.setText(narrative.toString());
        });
    }

    private void log(String msg) {
        Platform.runLater(() -> logArea.appendText(msg + "\n"));
    }
}
