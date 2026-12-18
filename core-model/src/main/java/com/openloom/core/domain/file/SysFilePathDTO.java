package com.openloom.core.domain.file;

import lombok.Data;

@Data
public class SysFilePathDTO {
    private Long id;
    private String path;
    private String hash;
    private Long size;
}
