package com.openloom.core.domain.file;

import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

@Data
@FieldNameConstants
public class FileDTO {
    private Long id;
    private String fileName;
    private String path;
    private Long size;
    private String hash;
    private String user;
    private LocalDateTime time;
}
