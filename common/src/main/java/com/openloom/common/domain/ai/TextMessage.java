package com.openloom.common.domain.ai;

import lombok.Data;

@Data
public class TextMessage {
    private final String type = "text";
    private String text;
}
