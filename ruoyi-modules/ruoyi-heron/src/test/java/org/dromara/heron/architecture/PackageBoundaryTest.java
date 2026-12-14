package org.dromara.heron.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 包边界契约：docs/architecture/2026-12-11-two-line-architecture.md §3.1 的可执行版本，无豁免。
 *
 * <p>顶层按两条业务线分：{@code article}（热点图文）与 {@code video}（Vibe 知识视频）互不依赖；
 * 两线共用的只有上游取材 {@code content}、执行内核 {@code kernel}、分发出口 {@code distribution}。
 * 线需要共享的东西下沉到共享层，不允许线间直接引用。
 */
@AnalyzeClasses(packages = "org.dromara.heron", importOptions = ImportOption.DoNotIncludeTests.class)
class PackageBoundaryTest {

    private static final String ROOT = "org.dromara.heron";
    private static final String API = ROOT + ".api..";
    private static final String APP = ROOT + ".app..";
    private static final String CONFIG = ROOT + ".config..";
    private static final String DOMAIN = ROOT + ".domain..";
    private static final String PERSISTENCE = ROOT + ".persistence..";
    private static final String KERNEL = ROOT + ".kernel..";
    private static final String CONTENT = ROOT + ".content..";
    private static final String DISTRIBUTION = ROOT + ".distribution..";
    private static final String ARTICLE = ROOT + ".article..";
    private static final String VIDEO = ROOT + ".video..";

    /** 顶层包白名单：不允许再长出按工序分的包（如已撤销的 studio）。 */
    @ArchTest
    static final ArchRule only_known_top_level_packages = classes()
        .should().resideInAnyPackage(ROOT, API, APP, CONFIG, DOMAIN, PERSISTENCE, KERNEL, CONTENT,
            DISTRIBUTION, ARTICLE, VIDEO);

    @ArchTest
    static final ArchRule domain_is_leaf = noClasses()
        .that().resideInAPackage(DOMAIN)
        .should().dependOnClassesThat().resideInAnyPackage(
            API, APP, CONFIG, PERSISTENCE, KERNEL, CONTENT, DISTRIBUTION, ARTICLE, VIDEO);

    @ArchTest
    static final ArchRule persistence_only_depends_on_domain = noClasses()
        .that().resideInAPackage(PERSISTENCE)
        .should().dependOnClassesThat().resideInAnyPackage(
            API, APP, CONFIG, KERNEL, CONTENT, DISTRIBUTION, ARTICLE, VIDEO);

    @ArchTest
    static final ArchRule config_only_depends_on_domain = noClasses()
        .that().resideInAPackage(CONFIG)
        .should().dependOnClassesThat().resideInAnyPackage(
            API, APP, PERSISTENCE, KERNEL, CONTENT, DISTRIBUTION, ARTICLE, VIDEO);

    @ArchTest
    static final ArchRule api_only_depends_on_domain = noClasses()
        .that().resideInAPackage(API)
        .should().dependOnClassesThat().resideInAnyPackage(
            APP, PERSISTENCE, KERNEL, CONTENT, DISTRIBUTION, ARTICLE, VIDEO);

    @ArchTest
    static final ArchRule kernel_does_not_depend_on_business = noClasses()
        .that().resideInAPackage(KERNEL)
        .should().dependOnClassesThat().resideInAnyPackage(APP, CONTENT, DISTRIBUTION, ARTICLE, VIDEO);

    @ArchTest
    static final ArchRule distribution_does_not_depend_on_lines = noClasses()
        .that().resideInAPackage(DISTRIBUTION)
        .should().dependOnClassesThat().resideInAnyPackage(APP, CONTENT, ARTICLE, VIDEO);

    @ArchTest
    static final ArchRule content_does_not_depend_on_lines = noClasses()
        .that().resideInAPackage(CONTENT)
        .should().dependOnClassesThat().resideInAnyPackage(APP, DISTRIBUTION, ARTICLE, VIDEO);

    @ArchTest
    static final ArchRule article_does_not_depend_on_video = noClasses()
        .that().resideInAPackage(ARTICLE)
        .should().dependOnClassesThat().resideInAnyPackage(APP, VIDEO);

    @ArchTest
    static final ArchRule video_does_not_depend_on_article = noClasses()
        .that().resideInAPackage(VIDEO)
        .should().dependOnClassesThat().resideInAnyPackage(APP, ARTICLE);

    @ArchTest
    static final ArchRule controllers_do_not_touch_mappers = noClasses()
        .that().resideInAPackage(ROOT + ".app.controller..")
        .should().dependOnClassesThat().resideInAPackage(ROOT + ".persistence.mapper..");
}
