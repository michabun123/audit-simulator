package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.domain.SourceDocument;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

public final class Hashing {

    /** Basis hash for files without documents. */
    public static final String EMPTY_SET = sha256("");

    private Hashing() {
    }

    /** Same formula as the SQL in FileRepository.documentSetHashes: sha256 of sorted content hashes joined by ','. */
    public static String documentSet(List<SourceDocument> docs) {
        return sha256(String.join(",", docs.stream().map(SourceDocument::contentHash).sorted().toList()));
    }

    public static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
