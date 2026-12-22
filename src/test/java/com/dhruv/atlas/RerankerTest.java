package com.dhruv.atlas;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import org.junit.jupiter.api.Test;

import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

public class RerankerTest {
    //@Test
    void test() throws Exception {
        Path modelPath = Path.of("src/main/resources/bge-reranker-v2-m3-onnx/model.onnx")
                .toAbsolutePath();

        if (!Files.exists(modelPath)) {
            throw new IllegalStateException("Model file not found: " + modelPath);
        }

        OrtEnvironment env = OrtEnvironment.getEnvironment();

        long[] inputIds = {0L, 100L, 200L, 2L, 300L, 2L};
        long[] attentionMask = {1L, 1L, 1L, 1L, 1L, 1L};
        long[] shape = {1L, 6L};

        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions();
             OrtSession session = env.createSession(modelPath.toString(), options);
             OnnxTensor idsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(inputIds), shape);
             OnnxTensor maskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(attentionMask), shape);
             OrtSession.Result result = session.run(Map.of(
                     "input_ids", idsTensor,
                     "attention_mask", maskTensor
             ))) {

            float[][] logits = (float[][]) result.get("logits").orElseThrow().getValue();
            System.out.println("Score (logit): " + logits[0][0]);
        }
    }
}
