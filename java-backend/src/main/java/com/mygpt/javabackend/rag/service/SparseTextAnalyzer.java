package com.mygpt.javabackend.rag.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 负责 sparse/BM25 索引使用的轻量分词。
 * 当前实现不依赖外部分词器：英文按词切分，中文和混合文本补充 2-gram，保证短中文查询也能命中。
 */
@Component
public class SparseTextAnalyzer {

    private static final int MAX_TERM_LENGTH = 120;
    private static final Pattern TOKEN_SPLIT_PATTERN = Pattern.compile("[\\s\\p{Punct}，。！？；：、（）【】《》“”‘’]+");

    /**
     * 文档索引用词允许重复，用于统计 term frequency 和 document length。
     */
    public List<String> documentTerms(String content) {
        if (!StringUtils.hasText(content)) {
            return List.of();
        }
        List<String> terms = new ArrayList<>();
        String normalized = content.toLowerCase(Locale.ROOT);
        for (String token : TOKEN_SPLIT_PATTERN.split(normalized)) {
            addTerm(terms, token);
        }
        for (int index = 0; index + 2 <= normalized.length(); index++) {
            addTerm(terms, normalized.substring(index, index + 2));
        }
        return terms;
    }

    /**
     * 查询用词去重后保持顺序，便于稳定生成 SQL IN 参数和后续评分。
     */
    public Set<String> queryTerms(String query) {
        LinkedHashSet<String> terms = new LinkedHashSet<>();
        String normalized = query == null ? "" : query.toLowerCase(Locale.ROOT);
        for (String token : TOKEN_SPLIT_PATTERN.split(normalized)) {
            addTerm(terms, token);
        }
        for (int index = 0; index + 2 <= normalized.length(); index++) {
            addTerm(terms, normalized.substring(index, index + 2));
        }
        return terms;
    }

    private void addTerm(List<String> terms, String value) {
        String term = normalizeTerm(value);
        if (term != null) {
            terms.add(term);
        }
    }

    private void addTerm(Set<String> terms, String value) {
        String term = normalizeTerm(value);
        if (term != null) {
            terms.add(term);
        }
    }

    private String normalizeTerm(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String term = value.trim();
        if (!StringUtils.hasText(term) || TOKEN_SPLIT_PATTERN.matcher(term).matches()) {
            return null;
        }
        return term.length() <= MAX_TERM_LENGTH ? term : term.substring(0, MAX_TERM_LENGTH);
    }
}
