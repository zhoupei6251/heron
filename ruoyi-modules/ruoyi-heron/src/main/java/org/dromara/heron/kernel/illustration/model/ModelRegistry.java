package org.dromara.heron.kernel.illustration.model;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 插画模型注册表：启动期扫描 {@code model/*.json}，逐个校验后登记。
 *
 * <p>目录即注册表，没有总索引；新增模型只加一个文件。支持 {@code image} 与 {@code text} 两种模态：
 * image 校验厂商适配器与能力声明，text 校验模型名、厂商与对话端点。以下情况直接抛
 * {@link IllegalStateException} 让启动失败，不静默跳过：{@code id} 与文件名不一致、{@code id} 重复、
 * {@code modality} 不是 image/text、image 的 {@code vendor} 没有对应适配器 bean、
 * 已启用模型声明的能力超出范围。
 *
 * <p>能力越权校验只针对 {@code enabled=true} 的模型：未启用模型尚未接入链，允许先按厂商文档声明完整能力
 * （如 FLUX.2 的参考图能力）等待适配器补齐；一旦启用仍会失败。
 */
@Slf4j
@Component
public class ModelRegistry {

    /** 模型定义资源模式：打包成 jar 后 {@code classpath*} 仍能列全。 */
    public static final String RESOURCE_PATTERN = "classpath*:model/*.json";
    private static final String JSON_SUFFIX = ".json";
    /** 模型 JSON 允许附加注释字段（如 {@code _comment}）；能力字段仍逐个显式校验。 */
    private static final JsonMapper JSON = JsonMapper.builder()
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .build();

    private final Map<String, IllustrationModelSpec> specs;
    private final Map<String, ImageModelAdapter> adapters;

    /**
     * Spring 装配构造器：扫描 classpath 模型目录并校验。
     *
     * @param adapterList 容器里全部 {@link ImageModelAdapter} bean
     */
    @Autowired
    public ModelRegistry(List<ImageModelAdapter> adapterList) {
        this(adapterList, load(new PathMatchingResourcePatternResolver(), RESOURCE_PATTERN));
    }

    /** 单测与脚本用：按指定资源模式读取模型定义，不依赖 Spring 上下文。 */
    ModelRegistry(List<ImageModelAdapter> adapterList, ResourcePatternResolver resolver, String pattern) {
        this(adapterList, load(resolver, pattern));
    }

    /** 单测与脚本用：直接传入已解析的模型定义列表。 */
    ModelRegistry(List<ImageModelAdapter> adapterList, IllustrationModelSpec... directSpecs) {
        this(adapterList, directItems(directSpecs));
    }

    private ModelRegistry(List<ImageModelAdapter> adapterList, List<LoadedSpec> loaded) {
        Map<String, ImageModelAdapter> adapterMap = adaptersByVendor(adapterList);
        Map<String, IllustrationModelSpec> registered = new LinkedHashMap<>();
        for (LoadedSpec item : loaded) {
            IllustrationModelSpec spec = item.spec();
            if (spec == null) throw new IllegalStateException("插画模型定义为空");
            if (spec.id() == null || spec.id().isBlank()) {
                throw new IllegalStateException("插画模型缺少 id（来源=" + item.source() + "）");
            }
            if (item.expectedId() != null && !item.expectedId().equals(spec.id())) {
                throw new IllegalStateException("插画模型 id 与文件名不一致：id=" + spec.id()
                    + " file=" + item.expectedId() + JSON_SUFFIX);
            }
            if (registered.containsKey(spec.id())) {
                throw new IllegalStateException("插画模型 id 重复：" + spec.id());
            }
            String modality = spec.modality();
            if (!"image".equals(modality) && !"text".equals(modality)) {
                throw new IllegalStateException("模型 " + spec.id() + " 的 modality 必须是 image 或 text，实际=" + modality);
            }
            if (spec.model() == null || spec.model().isBlank()) {
                throw new IllegalStateException("模型 " + spec.id() + " 缺少 model");
            }
            if (spec.cost() == null) {
                throw new IllegalStateException("模型 " + spec.id() + " 缺少 cost");
            }
            validateQuality(spec);
            validateReasoning(spec);
            if ("image".equals(modality)) {
                ImageModelAdapter adapter = adapterMap.get(spec.vendor());
                if (adapter == null) {
                    throw new IllegalStateException("模型 " + spec.id() + " 的 vendor 没有对应适配器：" + spec.vendor()
                        + "；已登记适配器=" + adapterMap.keySet());
                }
                if (spec.enabled()) {
                    validateImageCapabilities(spec, adapter);
                    if (!adapter.configured()) {
                        log.warn("插画模型 {} 已启用但厂商 {} 未配置凭据，运行期调用将不满足 configured()",
                            spec.id(), spec.vendor());
                    }
                }
            } else if (spec.enabled()) {
                validateTextCapabilities(spec);
            }
            registered.put(spec.id(), spec);
        }
        this.specs = Map.copyOf(registered);
        this.adapters = Map.copyOf(adapterMap);
        log.info("模型注册表加载完成 pattern={} count={} image={} text={} enabled={}", RESOURCE_PATTERN,
            registered.size(), imageIds().size(), registered.size() - imageIds().size(),
            registered.values().stream().filter(IllustrationModelSpec::enabled).count());
    }

    /**
     * 按 id 取模型定义。
     *
     * @param id 注册表模型 id
     * @return 对应的模型定义
     * @throws HeronBusinessException 400 {@code article_image_input} 未登记；与 {@code ArticleImageSources}
     *         未登记图源同口径，文章线可按业务失败统一处理
     */
    public IllustrationModelSpec require(String id) {
        IllustrationModelSpec spec = id == null ? null : specs.get(id);
        if (spec == null) {
            throw new HeronBusinessException(400, "article_image_input",
                "未登记的插画模型：" + id + "；可用模型=" + imageIds());
        }
        if (!"image".equals(spec.modality())) {
            throw new HeronBusinessException(400, "article_image_input",
                "不是插画模型：" + id + "；可用模型=" + imageIds());
        }
        return spec;
    }

    /** 按用途标签查已启用的文本模型（author / reviewer / jev），未登记时返回空。 */
    public java.util.Optional<IllustrationModelSpec> textModelByRole(String role) {
        return specs.values().stream()
            .filter(spec -> "text".equals(spec.modality()) && spec.enabled() && java.util.Objects.equals(role, spec.role()))
            .findFirst();
    }

    /**
     * 按上游模型名查已启用文本模型声明的思考强度。
     *
     * @param model 上游模型 id（如 {@code deepseek/deepseek-v4.1-flash}）
     * @return 模型 JSON 的 {@code reasoning.effort}；未登记或未声明时为空
     */
    public java.util.Optional<String> textReasoningEffort(String model) {
        if (model == null || model.isBlank()) {
            return java.util.Optional.empty();
        }
        return specs.values().stream()
            .filter(spec -> "text".equals(spec.modality()) && spec.enabled() && model.equals(spec.model()))
            .map(IllustrationModelSpec::reasoning)
            .filter(java.util.Objects::nonNull)
            .map(IllustrationModelSpec.Reasoning::effort)
            .findFirst();
    }

    /** 已登记的 image 模型 id，供插画链配置校验与日志。 */
    public Set<String> imageIds() {
        return specs.values().stream().filter(spec -> "image".equals(spec.modality()))
            .map(IllustrationModelSpec::id).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /**
     * 解析并校验一条模型链；逗号分隔、去重、拒绝空链、未登记 id 与未启用模型，
     * 与 {@code ArticleImageSources.requireChain} 同口径。
     *
     * @param chain  逗号分隔的有序模型 id 链
     * @param origin 配置项名，只用于错误信息定位
     * @return 去重后的模型 id 列表
     * @throws IllegalArgumentException 链为空或含未登记 id
     * @throws IllegalStateException    链里含未启用模型
     */
    public List<String> requireChain(String chain, String origin) {
        var ids = new LinkedHashSet<String>();
        for (String item : (chain == null ? "" : chain).split(",")) {
            String id = item.strip().toLowerCase(Locale.ROOT);
            if (id.isEmpty()) continue;
            IllustrationModelSpec spec = specs.get(id);
            if (spec == null || !"image".equals(spec.modality())) {
                throw new IllegalArgumentException(origin + " 里有未登记的插画模型：" + id
                    + "；可用模型=" + imageIds());
            }
            if (!spec.enabled()) {
                throw new IllegalStateException(origin + " 里的插画模型 " + id + " 未启用");
            }
            ids.add(id);
        }
        if (ids.isEmpty()) throw new IllegalArgumentException(origin + " 不能为空");
        return List.copyOf(ids);
    }

    /**
     * 按模型质量评分从高到低重排一条已校验的模型链；同分保持调用方给定的顺序。
     *
     * <p>链的调用顺序由质量决定，而不是配置书写顺序：配置里只表达「用哪几个」，
     * 质量由模型 JSON 的 {@code quality.score} 人工维护。</p>
     *
     * @param ids 模型 id 列表，可含未登记项（按质量最低处理，交由调用方决定是否跳过）
     * @return 按质量降序的新列表
     */
    public List<String> orderByQuality(List<String> ids) {
        List<String> ordered = new ArrayList<>(ids);
        // List.sort 是稳定排序，同分保留配置顺序；未登记或未声明质量的模型排最后。
        ordered.sort(Comparator.comparingInt((String id) -> {
            IllustrationModelSpec spec = specs.get(id);
            return spec == null || spec.quality() == null ? Integer.MIN_VALUE : spec.quality().sortScore();
        }).reversed());
        return List.copyOf(ordered);
    }

    /**
     * 默认候选链准入：先过滤未启用、非 image 模态、缺失 {@code quality.score} 或分数低于准入门槛的模型，
     * 再按质量分从高到低排序；被跳过的模型逐条记 WARN（模型 id、分数、门槛、原因）。
     *
     * <p>准入门槛只影响默认候选链；模型仍留在注册表中，供显式指定或对照实验调用。
     * {@code minQualityScore <= 0} 表示不按质量分过滤（保留旧行为）；未登记 id 原样返回，
     * 由调用方按「模型不可用」跳过。</p>
     *
     * @param ids             配置的模型链
     * @param minQualityScore 最低准入 quality.score（0–100）；{@code <= 0} 不过滤
     * @return 通过准入的模型链，按 quality.score 降序
     */
    public List<String> admittedChain(List<String> ids, int minQualityScore) {
        List<String> admitted = new ArrayList<>();
        for (String id : ids) {
            IllustrationModelSpec spec = specs.get(id);
            if (spec == null || !"image".equals(spec.modality())) {
                // 未登记与非插画模型交给调用方按「不可用」跳过，保持原日志与降级语义。
                admitted.add(id);
                continue;
            }
            Integer score = spec.quality() == null ? null : spec.quality().score();
            if (!spec.enabled()) {
                log.warn("插画模型未启用，跳过默认候选链 modelId={} score={} threshold={} reason=未启用",
                    id, score, minQualityScore);
                continue;
            }
            if (minQualityScore > 0) {
                if (score == null) {
                    log.warn("插画模型缺少 quality.score，跳过默认候选链 modelId={} score=null threshold={} reason=缺少质量评分",
                        id, minQualityScore);
                    continue;
                }
                if (score < minQualityScore) {
                    log.warn("插画模型质量分低于准入线，跳过默认候选链 modelId={} score={} threshold={} reason=低于门槛",
                        id, score, minQualityScore);
                    continue;
                }
            }
            admitted.add(id);
        }
        return orderByQuality(admitted);
    }

    /** 已登记的模型 id（含未启用），供配置校验与日志。 */
    public Set<String> registeredIds() {
        return Set.copyOf(specs.keySet());
    }

    /** 按厂商取适配器；注册表已保证已登记模型的 vendor 有适配器。 */
    ImageModelAdapter adapter(String vendor) {
        return adapters.get(vendor);
    }

    /** 质量分只允许 0–100；越界视为配置错误，启动失败而不是静默排到最后。 */
    private static void validateQuality(IllustrationModelSpec spec) {
        IllustrationModelSpec.Quality quality = spec.quality();
        if (quality == null || quality.score() == null) return;
        if (quality.score() < 0 || quality.score() > 100) {
            throw new IllegalStateException("模型 " + spec.id() + " 的 quality.score 必须在 0–100，实际="
                + quality.score());
        }
    }

    private static void validateImageCapabilities(IllustrationModelSpec spec, ImageModelAdapter adapter) {
        if (spec.baseUrl() == null || spec.baseUrl().isBlank()) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 缺少 baseUrl");
        }
        IllustrationModelSpec.Capabilities capabilities = spec.capabilities();
        if (!Boolean.TRUE.equals(capabilities.textToImage())) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 缺少 capabilities.textToImage=true");
        }
        Integer maxSteps = capabilities.maxSteps();
        if (maxSteps != null && maxSteps > adapter.maxSteps()) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 声明 maxSteps=" + maxSteps
                + " 超过适配器 " + adapter.vendor() + " 上限 " + adapter.maxSteps());
        }
        Set<String> formats = capabilities.outputFormats();
        if (formats == null) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 缺少 capabilities.outputFormats");
        }
        Set<String> supported = adapter.supportedOutputFormats();
        for (String format : formats) {
            if (!supported.contains(format)) {
                throw new IllegalStateException("插画模型 " + spec.id() + " 声明输出格式 " + format
                    + " 超出适配器 " + adapter.vendor() + " 支持范围 " + supported);
            }
        }
        if (Boolean.TRUE.equals(capabilities.referenceImage()) && !adapter.supportsReferenceImage()) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 声明参考图能力，但适配器 " + adapter.vendor() + " 不支持");
        }
        validateDefaults(spec, adapter);
        validateRetry(spec);
        validateCircuit(spec);
    }

    private static void validateDefaults(IllustrationModelSpec spec, ImageModelAdapter adapter) {
        IllustrationModelSpec.Defaults defaults = spec.defaults();
        if (defaults == null) return;
        if (defaults.steps() != null) {
            Integer maxSteps = spec.capabilities().maxSteps();
            if (defaults.steps() <= 0) {
                throw new IllegalStateException("插画模型 " + spec.id() + " 的 defaults.steps 必须为正数");
            }
            int limit = maxSteps != null ? maxSteps : adapter.maxSteps();
            if (defaults.steps() > limit) {
                throw new IllegalStateException("插画模型 " + spec.id() + " 的 defaults.steps=" + defaults.steps()
                    + " 超过上限 " + limit);
            }
        }
        if (defaults.size() != null && !defaults.size().isBlank() && !isValidPixelSize(defaults.size())) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 的 defaults.size 格式无效：" + defaults.size());
        }
    }

    private static void validateRetry(IllustrationModelSpec spec) {
        IllustrationModelSpec.Retry retry = spec.retry();
        if (retry == null) return;
        if (retry.maxRetries() != null && retry.maxRetries() < 0) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 的 retry.maxRetries 不能为负数");
        }
        if (retry.initialDelayMs() != null && retry.initialDelayMs() < 0) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 的 retry.initialDelayMs 不能为负数");
        }
        if (retry.maxDelayMs() != null && retry.maxDelayMs() < 0) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 的 retry.maxDelayMs 不能为负数");
        }
        if (retry.backoffMultiplier() != null && retry.backoffMultiplier() <= 0) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 的 retry.backoffMultiplier 必须大于 0");
        }
    }

    private static void validateCircuit(IllustrationModelSpec spec) {
        IllustrationModelSpec.Circuit circuit = spec.circuit();
        if (circuit == null) return;
        if (circuit.openSeconds() != null && circuit.openSeconds() <= 0) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 的 circuit.openSeconds 必须大于 0");
        }
    }

    private static boolean isValidPixelSize(String size) {
        String[] parts = size.strip().split("x", -1);
        if (parts.length != 2) return false;
        try {
            return Integer.parseInt(parts[0]) > 0 && Integer.parseInt(parts[1]) > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** 思考强度声明自校验：options 非空，effort 必须落在 options 内。 */
    private static void validateReasoning(IllustrationModelSpec spec) {
        IllustrationModelSpec.Reasoning reasoning = spec.reasoning();
        if (reasoning == null) return;
        List<String> options = reasoning.options();
        if (options == null || options.isEmpty()
            || options.stream().anyMatch(option -> option == null || option.isBlank())) {
            throw new IllegalStateException("模型 " + spec.id() + " 的 reasoning.options 必须是非空档位列表");
        }
        String effort = reasoning.effort();
        if (effort == null || effort.isBlank()) {
            throw new IllegalStateException("模型 " + spec.id() + " 缺少 reasoning.effort");
        }
        if (!options.contains(effort)) {
            throw new IllegalStateException("模型 " + spec.id() + " 的 reasoning.effort=" + effort
                + " 不在 reasoning.options " + options + " 内");
        }
    }

    private static void validateTextCapabilities(IllustrationModelSpec spec) {
        IllustrationModelSpec.Capabilities capabilities = spec.capabilities();
        if (spec.vendor() == null || spec.vendor().isBlank()) {
            throw new IllegalStateException("文本模型 " + spec.id() + " 缺少 vendor");
        }
        if (!Boolean.TRUE.equals(capabilities.chatCompletions())
            && !Boolean.TRUE.equals(capabilities.messages())
            && !Boolean.TRUE.equals(capabilities.responses())) {
            throw new IllegalStateException("文本模型 " + spec.id() + " 至少声明 chatCompletions / messages / responses 之一");
        }
        if (capabilities.contextLength() != null && capabilities.contextLength() <= 0) {
            throw new IllegalStateException("文本模型 " + spec.id() + " 的 contextLength 必须为正数");
        }
    }

    private static Map<String, ImageModelAdapter> adaptersByVendor(List<ImageModelAdapter> adapterList) {
        Map<String, ImageModelAdapter> map = new LinkedHashMap<>();
        if (adapterList == null) return map;
        for (ImageModelAdapter adapter : adapterList) {
            if (adapter == null || adapter.vendor() == null || adapter.vendor().isBlank()) {
                throw new IllegalStateException("插画模型适配器缺少 vendor 标识");
            }
            if (map.put(adapter.vendor(), adapter) != null) {
                throw new IllegalStateException("插画模型厂商适配器重复：" + adapter.vendor());
            }
        }
        return map;
    }

    private static List<LoadedSpec> directItems(IllustrationModelSpec[] directSpecs) {
        List<LoadedSpec> items = new ArrayList<>();
        if (directSpecs == null) return items;
        for (IllustrationModelSpec spec : directSpecs) {
            items.add(new LoadedSpec(null, spec, "direct"));
        }
        return items;
    }

    private static List<LoadedSpec> load(ResourcePatternResolver resolver, String pattern) {
        Resource[] resources;
        try {
            resources = resolver.getResources(pattern);
        } catch (IOException e) {
            throw new IllegalStateException("插画模型定义扫描失败 pattern=" + pattern, e);
        }
        List<LoadedSpec> loaded = new ArrayList<>();
        for (Resource resource : resources) {
            String filename = resource.getFilename();
            if (filename == null || !filename.endsWith(JSON_SUFFIX)) continue;
            String expectedId = filename.substring(0, filename.length() - JSON_SUFFIX.length());
            String text;
            try (InputStream stream = resource.getInputStream()) {
                text = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("插画模型定义不可读：" + resource.getDescription(), e);
            }
            IllustrationModelSpec spec;
            try {
                spec = JSON.readValue(text, IllustrationModelSpec.class);
            } catch (JacksonException e) {
                throw new IllegalStateException("插画模型定义 JSON 无法解析：" + resource.getDescription()
                    + "：" + e.getMessage(), e);
            }
            loaded.add(new LoadedSpec(expectedId, spec, resource.getDescription()));
        }
        return loaded;
    }

    /** 读入的模型定义及其文件名对应的期望 id（直接注入时 expectedId 为 null）。 */
    private record LoadedSpec(String expectedId, IllustrationModelSpec spec, String source) { }
}
