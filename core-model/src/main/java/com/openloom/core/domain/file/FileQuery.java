package com.openloom.core.domain.file;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class FileQuery extends SortPageInfo {
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Long id;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String fileName;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String path;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<Long> size;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String hash;
    private String user;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> time;
}
