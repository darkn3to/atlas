package com.dhruv.atlas.config;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@Configuration
public class RerankerConfig {
    @Value("${atlas.reranker.dir:bge-reranker-v2-m3-onnx}")
    private String modelDir;

    @Value("${atlas.reranker.max_tokens:512}")
    private String maxTokens;

    @Bean
    public OrtEnvironment ortEnvironment() {
        return OrtEnvironment.getEnvironment();
    }

    @Bean(destroyMethod = "close")
    public OrtSession ortSession(OrtEnvironment env) {
        Path modelPath = Path.of(modelDir, "MiniLM.onnx").toAbsolutePath();
        if (!Files.exists(modelPath)) {
            log.warn("ONNX reranker model not found at {}. Reranking disabled.", modelPath);
            return null;
        }
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(4);
            options.setInterOpNumThreads(1);
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            return env.createSession(modelPath.toString(), options);
        } catch (OrtException e) {
            log.warn("Failed to initialize ONNX reranker session. Reranking disabled.", e);
            return null;
        }
    }

    @Bean(destroyMethod = "close")
    public HuggingFaceTokenizer rerankerTokenizer() {
        Path tokenizerPath = Path.of(modelDir, "MiniLMtokenizer.json").toAbsolutePath();
        if (!Files.exists(tokenizerPath)) {
            log.warn("ONNX reranker tokenizer not found at {}. Reranking disabled.", tokenizerPath);
            return null;
        }
        Path tokenizerConfigPath = Path.of(modelDir, "tokenizer_config.json").toAbsolutePath();
        if (!Files.exists(tokenizerConfigPath)) {
            log.warn("ONNX reranker tokenizer not found at {}. Reranking disabled.", tokenizerPath);
            return null;
        }
        try {
            Map<String, String> options = new HashMap<>();
            options.put("maxLength", maxTokens);
            options.put("truncation", "true");
            options.put("padding", "false");

            return HuggingFaceTokenizer.newInstance(
                    tokenizerPath,
                    tokenizerConfigPath.toString(),
                    options
            );
        } catch (IOException e) {
            log.warn("Failed to initialize ONNX reranker tokenizer. Reranking disabled.", e);
            return null;
        }
    }
}