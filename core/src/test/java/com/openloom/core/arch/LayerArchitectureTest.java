package com.openloom.core.arch;

import com.easy.query.core.annotation.Table;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CachePut;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.annotation.DbLock;
import com.openloom.common.annotation.Lock;
import com.openloom.core.annotation.auth.Admin;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.noear.solon.data.annotation.Transaction;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 分层边界门禁：core.dataflow 仅剩依赖 core 业务服务的保留节点（API/DB/通知/脚本），
 * 这类依赖属设计允许；已迁出的引擎由 dataflow_must_not_depend_on_core_business 守护。
 * <p>M6 模块拆分后追加模块级门禁：模型层不反向依赖实现、基础层不依赖业务编排层、
 * 编排层不依赖组装件、事务与实体注解只允许出现在约定位置。</p>
 */
@AnalyzeClasses(
        packages = {"com.openloom.core", "com.openloom.common", "com.openloom.dataflow"},
        importOptions = ImportOption.DoNotIncludeTests.class)
public class LayerArchitectureTest {

    @ArchTest
    static final ArchRule common_must_not_depend_on_core =
            noClasses().that().resideInAPackage("com.openloom.common..")
                    .should().dependOnClassesThat().resideInAPackage("com.openloom.core..");

    @ArchTest
    static final ArchRule domain_must_not_depend_on_service_controller_or_dataflow =
            noClasses().that().resideInAPackage("com.openloom.core.domain..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.openloom.core.service..",
                            "com.openloom.core.controller..",
                            "com.openloom.core.dataflow..");

    @ArchTest
    static final ArchRule utils_must_not_depend_on_controller_or_dataflow =
            noClasses().that().resideInAPackage("com.openloom.core.utils..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.openloom.core.controller..",
                            "com.openloom.core.dataflow..");

    @ArchTest
    static final ArchRule utils_must_not_depend_on_domain_or_service =
            noClasses().that().resideInAPackage("com.openloom.core.utils..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.openloom.core.domain..",
                            "com.openloom.core.service..");

    @ArchTest
    static final ArchRule log_entities_must_not_depend_on_utils =
            noClasses().that().resideInAPackage("com.openloom.core.domain.log..")
                    .should().dependOnClassesThat().resideInAPackage("com.openloom.core.utils..");

    @ArchTest
    static final ArchRule dataflow_must_not_depend_on_core_business =
            noClasses().that().resideInAPackage("com.openloom.dataflow..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.openloom.core.service..",
                            "com.openloom.core.domain..",
                            "com.openloom.core.controller..",
                            "com.openloom.core.dataflow..",
                            "com.openloom.core.listener..",
                            "com.openloom.core.interceptor..",
                            "com.openloom.core.converter..",
                            "com.openloom.core.strategy..",
                            "com.openloom.core.script..",
                            "com.openloom.core.annotation..");

    /**
     * core-model 承载的包集（实体、注解、常量、转换、校验、策略、序列化、配置、事件、监听器）
     */
    private static final String[] MODEL_PACKAGES = {
            "com.openloom.core.domain..",
            "com.openloom.core.annotation..",
            "com.openloom.core.constant..",
            "com.openloom.core.converter..",
            "com.openloom.core.validator..",
            "com.openloom.core.strategy..",
            "com.openloom.core.json..",
            "com.openloom.core.config..",
            "com.openloom.core.event..",
            "com.openloom.core.listener.."
    };

    /**
     * core-model 内允许被模型包引用的实现工具类（仅依赖 domain 与接口）
     */
    private static final DescribedPredicate<JavaClass> MODEL_ALLOWED_SERVICE_IMPL = describe(
            "model 允许引用的 service.impl 工具类",
            javaClass -> javaClass.getName().equals("com.openloom.core.service.impl.auth.AuthSupport")
                    || javaClass.getName().equals("com.openloom.core.service.impl.perm.PermCacheSupport")
                    || javaClass.getName().equals("com.openloom.core.service.impl.event.LocalEventEntitySupport"));

    /**
     * core-infra / core-iam / core-ai 承载的包集
     */
    private static final String[] FOUNDATION_PACKAGES = {
            "com.openloom.core.cache..",
            "com.openloom.core.service.impl.cache..",
            "com.openloom.core.service.impl.lock..",
            "com.openloom.core.service.impl.id..",
            "com.openloom.core.service.impl.http..",
            "com.openloom.core.service.impl.net..",
            "com.openloom.core.service.impl.monitor..",
            "com.openloom.core.service.impl.config..",
            "com.openloom.core.service.impl.api..",
            "com.openloom.core.controller.monitor..",
            "com.openloom.core.controller.config..",
            "com.openloom.core.controller.api..",
            "com.openloom.core.service.impl.auth..",
            "com.openloom.core.service.impl.perm..",
            "com.openloom.core.service.impl.user..",
            "com.openloom.core.service.impl.role..",
            "com.openloom.core.service.impl.dept..",
            "com.openloom.core.service.impl.post..",
            "com.openloom.core.service.impl.company..",
            "com.openloom.core.service.impl.menu..",
            "com.openloom.core.service.impl.res..",
            "com.openloom.core.service.impl.security..",
            "com.openloom.core.controller.auth..",
            "com.openloom.core.controller.user..",
            "com.openloom.core.controller.role..",
            "com.openloom.core.controller.dept..",
            "com.openloom.core.controller.post..",
            "com.openloom.core.controller.company..",
            "com.openloom.core.controller.menu..",
            "com.openloom.core.controller.res..",
            "com.openloom.core.controller.security..",
            "com.openloom.core.service.impl.ai..",
            "com.openloom.core.service.impl.mcp..",
            "com.openloom.core.service.mcp..",
            "com.openloom.core.controller.ai..",
            "com.openloom.core.controller.mcp.."
    };

    /**
     * core-biz 承载的包集（业务实现、查询管道、通知通道、数据流工具与控制器）
     */
    private static final String[] BIZ_PACKAGES = {
            "com.openloom.core.dataflow.notify..",
            "com.openloom.core.dataflow.engine..",
            "com.openloom.core.service.impl.bizCalc..",
            "com.openloom.core.service.impl.bizData..",
            "com.openloom.core.service.impl.bizDesign..",
            "com.openloom.core.service.impl.bizModule..",
            "com.openloom.core.service.impl.bizQuery..",
            "com.openloom.core.service.impl.cleanup..",
            "com.openloom.core.service.impl.configSync..",
            "com.openloom.core.service.impl.dataflow..",
            "com.openloom.core.service.impl.dict..",
            "com.openloom.core.service.impl.dyapi..",
            "com.openloom.core.service.impl.dydatasource..",
            "com.openloom.core.service.impl.dypage..",
            "com.openloom.core.service.impl.file..",
            "com.openloom.core.service.impl.flow..",
            "com.openloom.core.service.impl.log..",
            "com.openloom.core.service.impl.msg..",
            "com.openloom.core.service.impl.notice..",
            "com.openloom.core.service.impl.onlineComp..",
            "com.openloom.core.service.impl.schema..",
            "com.openloom.core.service.impl.script..",
            "com.openloom.core.service.impl.task..",
            "com.openloom.core.query..",
            "com.openloom.core.controller.bizCalc..",
            "com.openloom.core.controller.bizData..",
            "com.openloom.core.controller.bizDesign..",
            "com.openloom.core.controller.bizModule..",
            "com.openloom.core.controller.bizQuery..",
            "com.openloom.core.controller.configSync..",
            "com.openloom.core.controller.dataflow..",
            "com.openloom.core.controller.dict..",
            "com.openloom.core.controller.dyapi..",
            "com.openloom.core.controller.dydatasource..",
            "com.openloom.core.controller.dypage..",
            "com.openloom.core.controller.file..",
            "com.openloom.core.controller.flow..",
            "com.openloom.core.controller.log..",
            "com.openloom.core.controller.msg..",
            "com.openloom.core.controller.notice..",
            "com.openloom.core.controller.onlineComp..",
            "com.openloom.core.controller.schema..",
            "com.openloom.core.controller.script..",
            "com.openloom.core.controller.task.."
    };

    /**
     * core-biz 服务侧包集（不含 controller，用于断言不反向依赖组装件）
     */
    private static final String[] BIZ_SERVICE_PACKAGES = {
            "com.openloom.core.service.impl.bizCalc..",
            "com.openloom.core.service.impl.bizData..",
            "com.openloom.core.service.impl.bizDesign..",
            "com.openloom.core.service.impl.bizModule..",
            "com.openloom.core.service.impl.bizQuery..",
            "com.openloom.core.service.impl.cleanup..",
            "com.openloom.core.service.impl.configSync..",
            "com.openloom.core.service.impl.dataflow..",
            "com.openloom.core.service.impl.dict..",
            "com.openloom.core.service.impl.dyapi..",
            "com.openloom.core.service.impl.dydatasource..",
            "com.openloom.core.service.impl.dypage..",
            "com.openloom.core.service.impl.file..",
            "com.openloom.core.service.impl.flow..",
            "com.openloom.core.service.impl.log..",
            "com.openloom.core.service.impl.msg..",
            "com.openloom.core.service.impl.notice..",
            "com.openloom.core.service.impl.onlineComp..",
            "com.openloom.core.service.impl.schema..",
            "com.openloom.core.service.impl.script..",
            "com.openloom.core.service.impl.task..",
            "com.openloom.core.query..",
            "com.openloom.core.dataflow.notify.."
    };

    /**
     * service 包下的业务服务接口（I 前缀、非 impl 包），实现即 Facade
     */
    private static final DescribedPredicate<JavaClass> SERVICE_INTERFACE = describe(
            "service 包下的业务服务接口",
            javaClass -> javaClass.isInterface()
                    && javaClass.getPackageName().startsWith("com.openloom.core.service.")
                    && !javaClass.getPackageName().contains(".impl")
                    && javaClass.getSimpleName().startsWith("I"));

    /**
     * 未实现业务服务接口的类（即协作类 / 工具类）
     */
    private static final DescribedPredicate<JavaClass> NOT_SERVICE_FACADE = describe(
            "未实现 service 接口的类",
            javaClass -> javaClass.getAllRawInterfaces().stream().noneMatch(SERVICE_INTERFACE));

    /**
     * M5 拆分出的 Support 协作类：事务事件注册暂留此处（M5 已交付语义，后续专题收敛）
     */
    private static final DescribedPredicate<JavaClass> KNOWN_TRAN_UTILS_SUPPORT = describe(
            "M5 Support 类事务事件注册例外",
            javaClass -> javaClass.getName().equals("com.openloom.core.service.impl.bizDesign.BizDesignModelService")
                    || javaClass.getName().equals("com.openloom.core.service.impl.flow.FlowContextSupport"));

    /**
     * PayloadStore 与 core-biz 的 LogService 同包但归属 core-infra（split package 共享包名）
     */
    private static final DescribedPredicate<JavaClass> PAYLOAD_STORE = describe(
            "归属 core-infra 的 PayloadStore",
            javaClass -> javaClass.getName().startsWith("com.openloom.core.service.impl.log.PayloadStore"));

    /**
     * MsgPushServiceManager 随 msg 域迁入 core-biz，但 service.msg 包内其余接口仍属 core-model
     */
    private static final DescribedPredicate<JavaClass> MSG_PUSH_SERVICE_MANAGER = describe(
            "归属 core-biz 的 MsgPushServiceManager",
            javaClass -> javaClass.getName().equals("com.openloom.core.service.msg.MsgPushServiceManager"));

    private static final DescribedPredicate<JavaClass> BIZ_TARGET = resideInAnyPackage(BIZ_PACKAGES)
            .or(MSG_PUSH_SERVICE_MANAGER);

    @ArchTest
    static final ArchRule model_must_not_depend_on_service_impl =
            noClasses().that().resideInAnyPackage(MODEL_PACKAGES)
                    .should().dependOnClassesThat(
                            resideInAPackage("com.openloom.core.service.impl..")
                                    .and(not(MODEL_ALLOWED_SERVICE_IMPL)));

    @ArchTest
    static final ArchRule foundation_must_not_depend_on_biz =
            noClasses().that().resideInAnyPackage(FOUNDATION_PACKAGES)
                    .should().dependOnClassesThat(
                            BIZ_TARGET.and(not(PAYLOAD_STORE)));

    @ArchTest
    static final ArchRule biz_must_not_depend_on_controller_or_startup =
            noClasses().that().resideInAnyPackage(BIZ_SERVICE_PACKAGES)
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.openloom.core.controller..",
                            "com.openloom.core.startup..");

    @ArchTest
    static final ArchRule transaction_only_on_service_facades =
            noClasses().that().resideInAPackage("com.openloom.core.service.impl..")
                    .and(NOT_SERVICE_FACADE)
                    .should().beAnnotatedWith(Transaction.class);

    @ArchTest
    static final ArchRule tran_utils_only_on_service_facades =
            noClasses().that().resideInAPackage("com.openloom.core.service.impl..")
                    .and(NOT_SERVICE_FACADE)
                    .and(not(KNOWN_TRAN_UTILS_SUPPORT))
                    .should().dependOnClassesThat().haveFullyQualifiedName("org.noear.solon.data.tran.TranUtils");

    @ArchTest
    static final ArchRule only_domain_may_carry_table_annotation =
            noClasses().that().resideOutsideOfPackage("com.openloom.core.domain..")
                    .should().beAnnotatedWith(Table.class);

    /**
     * 事务元数据载体：ConfigSyncTargetService 通过反射读取该 private 方法上的 @Transaction
     * 交给 TranUtils.execute 使用，不参与 Solon 代理调用，允许非 public
     */
    private static final DescribedPredicate<JavaMethod> TRAN_META_HOLDER = describe(
            "事务元数据载体 transactionMetaHolder",
            method -> method.getOwner().getName().equals("com.openloom.core.service.impl.configSync.ConfigSyncTargetService")
                    && method.getName().equals("transactionMetaHolder"));

    /**
     * 拦截器注解只能出现在 public 方法上：Solon 代理只重写 public 方法，
     * 非 public 方法带拦截器注解会触发类被代理，但调用直接在未注入字段的空壳代理实例上执行
     */
    @ArchTest
    static final ArchRule interceptor_annotations_only_on_public_methods =
            methods().that()
                    .areAnnotatedWith(Cache.class)
                    .or().areAnnotatedWith(CacheRemove.class)
                    .or().areAnnotatedWith(CachePut.class)
                    .or().areAnnotatedWith(Lock.class)
                    .or().areAnnotatedWith(DbLock.class)
                    .or().areAnnotatedWith(SuperAdmin.class)
                    .or().areAnnotatedWith(Admin.class)
                    .or().areAnnotatedWith(Transaction.class)
                    .and(not(TRAN_META_HOLDER))
                    .should().bePublic();
}
