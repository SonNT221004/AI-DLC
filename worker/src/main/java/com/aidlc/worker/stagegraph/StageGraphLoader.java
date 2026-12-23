package com.aidlc.worker.stagegraph;

import com.aidlc.contracts.stagegraph.StageGraph;
import com.aidlc.contracts.stagegraph.StageGraphs;
import com.aidlc.contracts.stagegraph.StageStep;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Đọc {@code stage-graph.json}: từ thư mục skills cấu hình ({@code aidlc.skills.directory}) hoặc từ
 * classpath {@code skills/} (jar đóng gói sẵn thư mục skills của repo). Graph sai cấu trúc → lỗi ngay.
 */
public final class StageGraphLoader {

    public static final String FILE = "stage-graph.json";

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private StageGraphLoader() {
    }

    /** @param skillsDirectory thư mục skills; null/rỗng = classpath {@code skills/} */
    public static StageGraph load(String skillsDirectory) {
        if (skillsDirectory == null || skillsDirectory.isBlank()) {
            try (InputStream in = StageGraphLoader.class.getClassLoader().getResourceAsStream("skills/" + FILE)) {
                if (in == null) {
                    throw new IllegalStateException("classpath:skills/" + FILE + " not found");
                }
                return parse(in, "classpath:skills/" + FILE);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        Path file = Path.of(skillsDirectory).resolve(FILE);
        try (InputStream in = Files.newInputStream(file)) {
            return parse(in, file.toString());
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }

    public static StageGraph parse(InputStream in, String source) throws IOException {
        StageGraph graph = MAPPER.readValue(in, StageGraph.class);
        List<String> errors = new ArrayList<>(StageGraphs.validate(graph));
        for (StageStep step : graph.allSteps()) {
            if (step.condition() != null) {
                try {
                    ConditionEvaluator.variables(step.condition());
                } catch (IllegalArgumentException e) {
                    errors.add("step " + step.id() + ": invalid condition: " + e.getMessage());
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new IllegalStateException("invalid stage graph " + source + ": " + errors);
        }
        return graph;
    }
}
