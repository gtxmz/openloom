package com.openloom.core.domain.log.proxy;

import com.easy.query.core.proxy.AbstractProxyEntity;
import com.easy.query.core.proxy.SQLSelectAsExpression;
import com.easy.query.core.proxy.columns.types.SQLAnyTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLBooleanTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLIntegerTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLLocalDateTimeTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLLongTypeColumn;
import com.easy.query.core.proxy.columns.types.SQLStringTypeColumn;
import com.easy.query.core.proxy.core.EntitySQLContext;
import com.easy.query.core.proxy.fetcher.AbstractFetcher;
import com.openloom.core.domain.log.LogExportStage;
import com.openloom.core.domain.log.LogExportTaskStatus;
import com.openloom.core.domain.log.SysLogExportTaskEntity;

/**
 * 进程日志导出任务实体代理（手写维护，字段顺序：本类声明顺序 → 继承审计字段）
 */
public class SysLogExportTaskEntityProxy extends AbstractProxyEntity<SysLogExportTaskEntityProxy, SysLogExportTaskEntity> {
    private static final Class<SysLogExportTaskEntity> entityClass = SysLogExportTaskEntity.class;
    public static final SysLogExportTaskEntityProxy TABLE = createTable().createEmpty();

    public static SysLogExportTaskEntityProxy createTable() {
        return new SysLogExportTaskEntityProxy();
    }

    public SysLogExportTaskEntityProxy() {
    }

    public SQLLongTypeColumn<SysLogExportTaskEntityProxy> userId() {
        return getLongTypeColumn("userId");
    }

    public SQLStringTypeColumn<SysLogExportTaskEntityProxy> userName() {
        return getStringTypeColumn("userName");
    }

    public SQLStringTypeColumn<SysLogExportTaskEntityProxy> account() {
        return getStringTypeColumn("account");
    }

    public SQLStringTypeColumn<SysLogExportTaskEntityProxy> mode() {
        return getStringTypeColumn("mode");
    }

    public SQLStringTypeColumn<SysLogExportTaskEntityProxy> dateFrom() {
        return getStringTypeColumn("dateFrom");
    }

    public SQLStringTypeColumn<SysLogExportTaskEntityProxy> dateTo() {
        return getStringTypeColumn("dateTo");
    }

    public SQLAnyTypeColumn<SysLogExportTaskEntityProxy, LogExportTaskStatus> status() {
        return getAnyTypeColumn("status", __cast(Object.class));
    }

    public SQLAnyTypeColumn<SysLogExportTaskEntityProxy, LogExportStage> stage() {
        return getAnyTypeColumn("stage", __cast(Object.class));
    }

    public SQLLongTypeColumn<SysLogExportTaskEntityProxy> processedBytes() {
        return getLongTypeColumn("processedBytes");
    }

    public SQLLongTypeColumn<SysLogExportTaskEntityProxy> totalBytes() {
        return getLongTypeColumn("totalBytes");
    }

    public SQLLongTypeColumn<SysLogExportTaskEntityProxy> processedLines() {
        return getLongTypeColumn("processedLines");
    }

    public SQLIntegerTypeColumn<SysLogExportTaskEntityProxy> nodeCount() {
        return getIntegerTypeColumn("nodeCount");
    }

    public SQLIntegerTypeColumn<SysLogExportTaskEntityProxy> emptyNodeCount() {
        return getIntegerTypeColumn("emptyNodeCount");
    }

    public SQLStringTypeColumn<SysLogExportTaskEntityProxy> nodeIds() {
        return getStringTypeColumn("nodeIds");
    }

    public SQLStringTypeColumn<SysLogExportTaskEntityProxy> fileName() {
        return getStringTypeColumn("fileName");
    }

    public SQLLongTypeColumn<SysLogExportTaskEntityProxy> fileSize() {
        return getLongTypeColumn("fileSize");
    }

    public SQLLongTypeColumn<SysLogExportTaskEntityProxy> fileId() {
        return getLongTypeColumn("fileId");
    }

    public SQLLocalDateTimeTypeColumn<SysLogExportTaskEntityProxy> finishTime() {
        return getLocalDateTimeTypeColumn("finishTime");
    }

    public SQLLocalDateTimeTypeColumn<SysLogExportTaskEntityProxy> expireTime() {
        return getLocalDateTimeTypeColumn("expireTime");
    }

    public SQLStringTypeColumn<SysLogExportTaskEntityProxy> error() {
        return getStringTypeColumn("error");
    }

    public SQLLongTypeColumn<SysLogExportTaskEntityProxy> id() {
        return getLongTypeColumn("id");
    }

    public SQLLocalDateTimeTypeColumn<SysLogExportTaskEntityProxy> createTime() {
        return getLocalDateTimeTypeColumn("createTime");
    }

    public SQLLongTypeColumn<SysLogExportTaskEntityProxy> createBy() {
        return getLongTypeColumn("createBy");
    }

    public SQLStringTypeColumn<SysLogExportTaskEntityProxy> createIp() {
        return getStringTypeColumn("createIp");
    }

    public SQLLocalDateTimeTypeColumn<SysLogExportTaskEntityProxy> updateTime() {
        return getLocalDateTimeTypeColumn("updateTime");
    }

    public SQLLongTypeColumn<SysLogExportTaskEntityProxy> updateBy() {
        return getLongTypeColumn("updateBy");
    }

    public SQLStringTypeColumn<SysLogExportTaskEntityProxy> updateIp() {
        return getStringTypeColumn("updateIp");
    }

    public SQLBooleanTypeColumn<SysLogExportTaskEntityProxy> deleted() {
        return getBooleanTypeColumn("deleted");
    }

    @Override
    public Class<SysLogExportTaskEntity> getEntityClass() {
        return entityClass;
    }

    @Override
    public SysLogExportTaskEntityProxy createNew() {
        return createTable();
    }

    public SysLogExportTaskEntityProxyFetcher FETCHER = new SysLogExportTaskEntityProxyFetcher(this, null, SQLSelectAsExpression.empty);

    public static class SysLogExportTaskEntityProxyFetcher extends AbstractFetcher<SysLogExportTaskEntityProxy, SysLogExportTaskEntity, SysLogExportTaskEntityProxyFetcher> {
        public SysLogExportTaskEntityProxyFetcher(SysLogExportTaskEntityProxy proxy, SysLogExportTaskEntityProxyFetcher prev, SQLSelectAsExpression sqlSelectAsExpression) {
            super(proxy, prev, sqlSelectAsExpression);
        }

        public SysLogExportTaskEntityProxyFetcher userId() {
            return add(getProxy().userId());
        }

        public SysLogExportTaskEntityProxyFetcher userName() {
            return add(getProxy().userName());
        }

        public SysLogExportTaskEntityProxyFetcher account() {
            return add(getProxy().account());
        }

        public SysLogExportTaskEntityProxyFetcher mode() {
            return add(getProxy().mode());
        }

        public SysLogExportTaskEntityProxyFetcher dateFrom() {
            return add(getProxy().dateFrom());
        }

        public SysLogExportTaskEntityProxyFetcher dateTo() {
            return add(getProxy().dateTo());
        }

        public SysLogExportTaskEntityProxyFetcher status() {
            return add(getProxy().status());
        }

        public SysLogExportTaskEntityProxyFetcher stage() {
            return add(getProxy().stage());
        }

        public SysLogExportTaskEntityProxyFetcher processedBytes() {
            return add(getProxy().processedBytes());
        }

        public SysLogExportTaskEntityProxyFetcher totalBytes() {
            return add(getProxy().totalBytes());
        }

        public SysLogExportTaskEntityProxyFetcher processedLines() {
            return add(getProxy().processedLines());
        }

        public SysLogExportTaskEntityProxyFetcher nodeCount() {
            return add(getProxy().nodeCount());
        }

        public SysLogExportTaskEntityProxyFetcher emptyNodeCount() {
            return add(getProxy().emptyNodeCount());
        }

        public SysLogExportTaskEntityProxyFetcher nodeIds() {
            return add(getProxy().nodeIds());
        }

        public SysLogExportTaskEntityProxyFetcher fileName() {
            return add(getProxy().fileName());
        }

        public SysLogExportTaskEntityProxyFetcher fileSize() {
            return add(getProxy().fileSize());
        }

        public SysLogExportTaskEntityProxyFetcher fileId() {
            return add(getProxy().fileId());
        }

        public SysLogExportTaskEntityProxyFetcher finishTime() {
            return add(getProxy().finishTime());
        }

        public SysLogExportTaskEntityProxyFetcher expireTime() {
            return add(getProxy().expireTime());
        }

        public SysLogExportTaskEntityProxyFetcher error() {
            return add(getProxy().error());
        }

        public SysLogExportTaskEntityProxyFetcher id() {
            return add(getProxy().id());
        }

        public SysLogExportTaskEntityProxyFetcher createTime() {
            return add(getProxy().createTime());
        }

        public SysLogExportTaskEntityProxyFetcher createBy() {
            return add(getProxy().createBy());
        }

        public SysLogExportTaskEntityProxyFetcher createIp() {
            return add(getProxy().createIp());
        }

        public SysLogExportTaskEntityProxyFetcher updateTime() {
            return add(getProxy().updateTime());
        }

        public SysLogExportTaskEntityProxyFetcher updateBy() {
            return add(getProxy().updateBy());
        }

        public SysLogExportTaskEntityProxyFetcher updateIp() {
            return add(getProxy().updateIp());
        }

        public SysLogExportTaskEntityProxyFetcher deleted() {
            return add(getProxy().deleted());
        }

        @Override
        protected SysLogExportTaskEntityProxyFetcher createFetcher(SysLogExportTaskEntityProxy cp, AbstractFetcher<SysLogExportTaskEntityProxy, SysLogExportTaskEntity, SysLogExportTaskEntityProxyFetcher> prev, SQLSelectAsExpression sqlSelectExpression) {
            return new SysLogExportTaskEntityProxyFetcher(cp, this, sqlSelectExpression);
        }
    }

    public static final class Fields {
        public static final String userId = "userId";
        public static final String userName = "userName";
        public static final String account = "account";
        public static final String mode = "mode";
        public static final String dateFrom = "dateFrom";
        public static final String dateTo = "dateTo";
        public static final String status = "status";
        public static final String stage = "stage";
        public static final String processedBytes = "processedBytes";
        public static final String totalBytes = "totalBytes";
        public static final String processedLines = "processedLines";
        public static final String nodeCount = "nodeCount";
        public static final String emptyNodeCount = "emptyNodeCount";
        public static final String nodeIds = "nodeIds";
        public static final String fileName = "fileName";
        public static final String fileSize = "fileSize";
        public static final String fileId = "fileId";
        public static final String finishTime = "finishTime";
        public static final String expireTime = "expireTime";
        public static final String error = "error";
        public static final String id = "id";
        public static final String createTime = "createTime";
        public static final String createBy = "createBy";
        public static final String createIp = "createIp";
        public static final String updateTime = "updateTime";
        public static final String updateBy = "updateBy";
        public static final String updateIp = "updateIp";
        public static final String deleted = "deleted";

        private Fields() {
        }
    }
}
