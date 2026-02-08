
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
    private final XYChart.Series<String, Number> chartData = new XYChart.Series<>();
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private volatile boolean isRunning = false;

    // --- CONFIGURATION ---
    private static final int THREAD_COUNT = 4;
    private static final String POISON_PILL = "STOP";
    
    // Hardcoded Stopwords (Replaces external NLP model)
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
        
        // Reset UI and Data
        log("Starting Task: " + taskName);
        chartData.getData().clear();
        frequencyMap.clear();
        urlQueue.clear();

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
                if (url.equals(POISON_PILL)) break;

                log("Consumer: Processing " + url);
                
                // Jsoup downloads the HTML
                Document doc = Jsoup.connect(url).get();

                if (isFeatureExtraction) {
                    extractDistinctiveFeatures(doc.body().text());
                } else {
                    extractSubHeadings(doc);
                }

                // Update UI safely
                updateChart();
            }
        } catch (Exception e) {
            log("Error: " + e.getMessage());
        }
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

    private void log(String msg) {
        Platform.runLater(() -> logArea.appendText(msg + "\n"));
    }
}
