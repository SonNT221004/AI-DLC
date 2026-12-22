package com.aidlc.contracts.stagegraph;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.notNull;

/**
 * Agent tham gia một bước.
 *
 * @param role         tên vai trong {@code skills/roles/} (ví dụ {@code architect}, {@code product-lead})
 * @param interaction  kiểu tương tác
 * @param purpose      tham gia để làm gì (ví dụ "bối cảnh kỹ thuật")
 */
public record Participant(String role, InteractionType interaction, String purpose) {

    public Participant {
        notBlank(role, "role");
        notNull(interaction, "interaction");
    }
}
