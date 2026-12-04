package org.dromara.heron.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 包边界契约：docs/architecture/2026-12-03-package-structure.md 的可执行版本。
 *
 * <p>先只固化已经做到的方向，历史债务（content -> studio、studio -> distribution、
 * api -> content.research）不放进规则，避免测试长期红灯；债务清理后再逐条收紧。
 */
@AnalyzeClasses(packages = "org.dromara.heron", importOptions = ImportOption.DoNotIncludeTests.class)
class PackageBoundaryTest {

    @ArchTest
    static final ArchRule domain_is_leaf = noClasses()
        .that().resideInAPackage("..domain..")
        .should().dependOnClassesThat().resideInAnyPackage(
            "..api..", "..app..", "..kernel..", "..content..", "..studio..",
            "..distribution..", "..persistence..", "..config..");

    @ArchTest
    static final ArchRule app_is_entry_only = noClasses()
        .that().resideOutsideOfPackage("..app..")
        .should().dependOnClassesThat().resideInAPackage("..app..");

    @ArchTest
    static final ArchRule kernel_does_not_depend_on_business_domains = noClasses()
        .that().resideInAPackage("..kernel..")
        .should().dependOnClassesThat().resideInAnyPackage(
            "..studio..", "..content..", "..distribution..", "..app..");

    @ArchTest
    static final ArchRule distribution_does_not_depend_on_business_domains = noClasses()
        .that().resideInAPackage("..distribution..")
        .should().dependOnClassesThat().resideInAnyPackage(
            "..studio..", "..content..", "..app..");

    @ArchTest
    static final ArchRule persistence_only_depends_on_domain = noClasses()
        .that().resideInAPackage("..persistence..")
        .should().dependOnClassesThat().resideInAnyPackage(
            "..api..", "..app..", "..kernel..", "..content..", "..studio..",
            "..distribution..", "..config..");

    @ArchTest
    static final ArchRule controllers_do_not_touch_mappers = noClasses()
        .that().resideInAPackage("..app.controller..")
        .should().dependOnClassesThat().resideInAPackage("..persistence.mapper..");
}
