package com.dhruv.atlas.reranker;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import com.dhruv.atlas.dto.SearchResult;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;

import javax.annotation.Nullable;
import java.util.*;

@Slf4j
@Service
public class Reranker {
    private final OrtEnvironment env;

    private final OrtSession session;

    private final HuggingFaceTokenizer rerankerTokenizer;

    record PairEncoding(
            long[][] tokenIDs,
            long[][] attentionMask,
            long[][] tokenTypeIds
            ) {}

    public Reranker(OrtEnvironment env, @Nullable OrtSession session, HuggingFaceTokenizer rerankerTokenizer) {
        this.env = env;
        this.session = session;
        this.rerankerTokenizer = rerankerTokenizer;
    }

    private String formatCandidateText(SearchResult result) {
        String pageTitle = result.getPageTitle() != null ? result.getPageTitle().trim() : "";
        String sectionPath = (result.getSectionPath() != null && !result.getSectionPath().isEmpty())
                ? String.join(" > ", result.getSectionPath())
                : "";
        String content = result.getContent() != null ? result.getContent().trim() : "";

        return "Page: " + pageTitle + "\n"
                + "Section: " + sectionPath + "\n"
                + content;
    }

    private PairEncoding encode(String query, @NonNull List<SearchResult> searchResults) {
        if (rerankerTokenizer == null || searchResults.isEmpty()) {
            return null;
        }

        int batchSize = searchResults.size();
        long[][] rawIds = new long[batchSize][];
        long[][] rawMasks = new long[batchSize][];
        long[][] rawTypeIds = new long[batchSize][];
        int actualMaxLen = 0;

        for (int i = 0; i < batchSize; i++) {
            Encoding enc = rerankerTokenizer.encode(query, formatCandidateText(searchResults.get(i)));
            rawIds[i] = enc.getIds();
            rawMasks[i] = enc.getAttentionMask();
            rawTypeIds[i] = enc.getTypeIds();
            actualMaxLen = Math.max(actualMaxLen, rawIds[i].length);
        }

        long[][] tokenIDs = new long[batchSize][actualMaxLen];
        long[][] attentionMask = new long[batchSize][actualMaxLen];
        long[][] tokenTypeIds = new long[batchSize][actualMaxLen];
        long padTokenId = 0L; // 0L for BERT/MiniLM; 1L for XLM-RoBERTa (bge-reranker-v2-m3)

        for (int i = 0; i < batchSize; i++) {
            int len = rawIds[i].length;
            System.arraycopy(rawIds[i], 0, tokenIDs[i], 0, len);
            System.arraycopy(rawMasks[i], 0, attentionMask[i], 0, len);
            System.arraycopy(rawTypeIds[i], 0, tokenTypeIds[i], 0, Math.min(len, rawTypeIds[i].length));
            Arrays.fill(tokenIDs[i], len, actualMaxLen, padTokenId);
        }

        return new PairEncoding(tokenIDs, attentionMask, tokenTypeIds);
    }


    private record ScoredResult(SearchResult result, float score) {}

    public void rerank(String query, List<SearchResult> searchResult) {
        if (session == null || searchResult == null || searchResult.size() <= 1) {
            return;
        }

        PairEncoding encoded = encode(query, searchResult);
        if (encoded == null) {
            return;
        }

        int batchSize = encoded.tokenIDs().length;
        int seqLen = encoded.tokenIDs()[0].length;
        long startMs = System.currentTimeMillis();

        OnnxTensor typeIdsTensor = null;
        try (OnnxTensor inputIdsTensor = OnnxTensor.createTensor(env, encoded.tokenIDs());
             OnnxTensor attentionMaskTensor = OnnxTensor.createTensor(env, encoded.attentionMask())) {

            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("input_ids", inputIdsTensor);
            inputs.put("attention_mask", attentionMaskTensor);

            if (session.getInputInfo().containsKey("token_type_ids")) {
                typeIdsTensor = OnnxTensor.createTensor(env, encoded.tokenTypeIds());
                inputs.put("token_type_ids", typeIdsTensor);
            }

            try (OrtSession.Result results = session.run(inputs)) {
                long elapsedMs = System.currentTimeMillis() - startMs;
                log.info("Reranked batchSize={} seqLen={} in {} ms", batchSize, seqLen, elapsedMs);

                float[][] logits = (float[][]) results.get("logits").orElseThrow().getValue();

                List<ScoredResult> scored = new ArrayList<>(searchResult.size());
                for (int i = 0; i < searchResult.size(); i++) {
                    scored.add(new ScoredResult(searchResult.get(i), logits[i][0]));
                }

                scored.sort(Comparator.comparingDouble(ScoredResult::score).reversed());

                for (int i = 0; i < scored.size(); i++) {
                    searchResult.set(i, scored.get(i).result());
                }
                log.info("Reranked stuff.");
            }
        } catch (OrtException e) {
            log.warn("ONNX reranking failed. Falling back to original result order.", e);
        } finally {
            if (typeIdsTensor != null) {
                typeIdsTensor.close();
            }
        }
    }
}
