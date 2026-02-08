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

public class SerpAnalyzer extends Application {

    // --- SHARED DATA ---
    private final BlockingQueue<String> urlQueue = new LinkedBlockingQueue<>();
    private final ConcurrentHashMap<String, Integer> frequencyMap = new ConcurrentHashMap<>();
    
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

    // --- CONFIGURATION ---
    private static final int THREAD_COUNT = 4;
    private static final String POISON_PILL = "STOP";
    
    //Stopwords (they replace external NLP model)
    private static final Set<String> STOP_WORDS = Set.of(
        "the", "and", "of", "to", "a", "in", "is", "that", "for", "it", "as", "was", "with", "on", 
        "are", "by", "be", "this", "an", "at", "which", "or", "from", "can", "have", "not", "has", 
        "but", "all", "their", "we", "study", "paper", "research", "based", "system", "using", "data",
        "results", "proposed", "analysis", "approach", "model", "used", "more", "also", "between"
    );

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
        Button btnCrime = new Button("Task 1: Crime Reporting Features");
        Button btnDeep = new Button("Task 2: Deep Learning Headers");
        Button btnStop = new Button("Stop Analysis");
        
        btnCrime.setOnAction(e -> startAnalysis("Crime", true));
        btnDeep.setOnAction(e -> startAnalysis("DeepLearning", false));
        btnStop.setOnAction(e -> stopAnalysis());

        controls.getChildren().addAll(new Label("Controls"), btnCrime, btnDeep, btnStop, new Label("Log"), logArea);
        controls.setPrefWidth(250);
        controls.setStyle("-fx-padding: 10;");

        root.setCenter(tabs);
        root.setRight(controls);

        stage.setScene(new Scene(root, 1000, 600));
        stage.setTitle("Multithreaded SERP Analyzer (No-Setup Version)");
        stage.show();
    }

    // --- ORCHESTRATION ---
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
        urlQueue.clear();
        resultsArea.clear();
        summaryLabel.setText("Summary: Analysis in progress...");
        narrativeSummary.setText("Analyzing " + taskName + " data...");

        // 1. Start Producer (Simulated SERP Fetcher)
        executor.submit(() -> produceUrls(taskName));

        // 2. Start Consumers (Workers)
        for (int i = 0; i < THREAD_COUNT; i++) {
            executor.submit(() -> consumeUrls(isFeatureTask));
        }
    }

    private void stopAnalysis() {
        isRunning = false;
        log("Stopping analysis...");
    }

    // --- PRODUCER: SIMULATE SEARCH ENGINE ---
    // Simulates a SERP by providing relevant Wikipedia/Academic URLs.
    // Real scraping requires API keys or gets blocked by CAPTCHAs.
    private void produceUrls(String topic) {
        try {
            log("Producer: Fetching results for " + topic + "...");
            Thread.sleep(1000); // Simulate network latency

            List<String> links = new ArrayList<>();
            if (topic.equals("Crime")) {
                links.add("https://en.wikipedia.org/wiki/Crime_analysis");
                links.add("https://en.wikipedia.org/wiki/Computer-aided_dispatch");
                links.add("https://en.wikipedia.org/wiki/Police");
                links.add("https://en.wikipedia.org/wiki/Intelligence-led_policing");
                links.add("https://en.wikipedia.org/wiki/Predictive_policing");
            } else {
                links.add("https://en.wikipedia.org/wiki/Deep_learning");
                links.add("https://en.wikipedia.org/wiki/Artificial_neural_network");
                links.add("https://en.wikipedia.org/wiki/Convolutional_neural_network");
                links.add("https://en.wikipedia.org/wiki/Recurrent_neural_network");
                links.add("https://en.wikipedia.org/wiki/Transformer_(machine_learning_model)");
            }

            for (String link : links) {
                if (!isRunning) break;
                urlQueue.put(link);
                log("Producer: Found " + link);
                Thread.sleep(500); // Stagger them slightly
            }

            // Signal end of queue
            for (int i = 0; i < THREAD_COUNT; i++) urlQueue.put(POISON_PILL);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // --- CONSUMER: PROCESS PAGES ---
    private void consumeUrls(boolean isFeatureExtraction) {
        try {
            while (isRunning) {
                String url = urlQueue.take();
                if (url.equals(POISON_PILL)) {
                    // Check if all threads finished
                    checkAndFinalize();
                    break;
                }

                log("Consumer: Processing " + url);
                
                // Jsoup downloads the HTML
                Document doc = Jsoup.connect(url).get();

                if (isFeatureExtraction) {
                    extractDistinctiveFeatures(doc.body().text());
                } else {
                    extractSubHeadings(doc);
                }

                processedPages++;
                // Update UI safely
                updateChart();
                updateResults();
            }
        } catch (Exception e) {
            log("Error: " + e.getMessage());
        }
    }

    // --- FINALIZATION ---
    private synchronized void checkAndFinalize() {
        // Simple completion check - called by each thread when it finishes
        executor.submit(() -> {
            try {
                Thread.sleep(2000); // Give time for all threads to finish
                Platform.runLater(() -> {
                    if (isRunning) {
                        isRunning = false;
                        log("\n✓ Analysis Complete!");
                        updateResults();
                        updateSummary();
                    }
                });
            } catch (InterruptedException ignored) {}
        });
    }

    // --- ALGORITHM 1: SIMPLE FREQUENCY ANALYSIS (No NLP) ---
    private void extractDistinctiveFeatures(String text) {
        // 1. Remove non-alphabetic chars
        String clean = text.replaceAll("[^a-zA-Z\\s]", "").toLowerCase();
        
        // 2. Tokenize
        String[] tokens = clean.split("\\s+");

        // 3. Filter and Count
        for (String token : tokens) {
            if (token.length() > 4 && !STOP_WORDS.contains(token)) {
                frequencyMap.merge(token, 1, Integer::sum);
            }
        }
    }

    // --- ALGORITHM 2: HEADER EXTRACTION ---
    private void extractSubHeadings(Document doc) {
        Elements headers = doc.select("h1, h2, h3");
        for (Element h : headers) {
            String text = h.text().replaceAll("[0-9.]", "").trim(); // Remove numbering
            if (text.length() > 3 && !text.equalsIgnoreCase("Contents")) {
                frequencyMap.merge(text, 1, Integer::sum);
            }
        }
    }

    // --- UI HELPERS ---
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
            // Sort all terms by frequency
            List<Map.Entry<String, Integer>> sortedResults = frequencyMap.entrySet().stream()
                .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                .collect(Collectors.toList());

            StringBuilder sb = new StringBuilder();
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
            
            // Statistics Summary
            String summary = String.format(
                "Summary: Processed %d pages | Found %d unique terms | Total occurrences: %d | Top term: '%s'",
                processedPages, totalTerms, totalOccurrences, topTerm
            );
            summaryLabel.setText(summary);
            
            // Generate Narrative Summary
            StringBuilder narrative = new StringBuilder();
            
            if (isFeatureTask) {
                narrative.append("The analysis focused on extracting distinctive features from crime-related content. ");
                narrative.append(String.format("After processing %d Wikipedia pages, the system identified %d unique terms ", 
                    processedPages, totalTerms));
                narrative.append(String.format("with a total of %d occurrences across all documents. ", totalOccurrences));
                
                if (!top5.isEmpty()) {
                    narrative.append("\n\nThe most prominent terms discovered were: ");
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
