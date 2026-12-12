package com.jobmatcher.vacancy;

import org.junit.jupiter.api.Test;
import org.springframework.ai.converter.BeanOutputConverter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;

/**
 * Checks the JSON schema Spring AI generates for {@link Vacancy} against the limits of Anthropic native structured
 * output: no recursion, no numeric or length constraints, no complex array constraints, and
 * {@code additionalProperties: false} on every object.
 */
class VacancySchemaTest {

	private static final Set<String> UNSUPPORTED_KEYWORDS = Set.of("minimum", "maximum", "exclusiveMinimum",
			"exclusiveMaximum", "multipleOf", "minLength", "maxLength", "minItems", "maxItems", "uniqueItems",
			"contains", "prefixItems", "oneOf", "not", "if", "then", "else");

	private final Map<String, Object> schema = new BeanOutputConverter<>(Vacancy.class).getJsonSchemaMap();

	@Test
	void usesNoUnsupportedKeywords() {
		assertThat(collectKeys(schema)).doesNotContainAnyElementsOf(UNSUPPORTED_KEYWORDS);
	}

	@Test
	void hasNoReferencesSoCannotBeRecursive() {
		assertThat(collectKeys(schema)).doesNotContain("$ref", "$defs", "definitions");
	}

	@Test
	void closesEveryObject() {
		assertThat(collectObjects(schema)).hasSize(3)
			.allSatisfy(object -> assertThat(object).containsEntry("additionalProperties", false));
	}

	@Test
	void requiresOnlyNonNullableVacancyFields() {
		assertThat(schema.get("required")).asInstanceOf(LIST)
			.containsExactlyInAnyOrder("title", "company", "workFormat", "requiredSkills", "niceToHaveSkills",
					"languages");
	}

	@Test
	void leavesEverySalaryFieldOptional() {
		assertThat(property(schema, "salary")).doesNotContainKey("required");
	}

	@Test
	void requiresOnlyLanguageNameInLanguageRequirement() {
		Map<String, Object> item = asMap(property(schema, "languages").get("items"));
		assertThat(item.get("required")).isEqualTo(List.of("language"));
	}

	@Test
	void describesEveryProperty() {
		List<Map<String, Object>> objects = collectObjects(schema);
		assertThat(objects).allSatisfy(object -> properties(object).values()
			.forEach(property -> assertThat(asMap(property)).containsKey("description")));
	}

	private static Set<String> collectKeys(Object node) {
		Set<String> keys = new HashSet<>();
		walk(node, map -> keys.addAll(map.keySet()));
		return keys;
	}

	private static List<Map<String, Object>> collectObjects(Object node) {
		List<Map<String, Object>> objects = new ArrayList<>();
		walk(node, map -> {
			if ("object".equals(map.get("type"))) {
				objects.add(map);
			}
		});
		return objects;
	}

	private static void walk(Object node, Consumer<Map<String, Object>> visitor) {
		if (node instanceof Map<?, ?> map) {
			visitor.accept(asMap(map));
			map.forEach((key, value) -> {
				if (!"properties".equals(key)) {
					walk(value, visitor);
				}
			});
			Object properties = map.get("properties");
			if (properties instanceof Map<?, ?> props) {
				props.values().forEach(value -> walk(value, visitor));
			}
		}
		else if (node instanceof List<?> list) {
			list.forEach(item -> walk(item, visitor));
		}
	}

	private static Map<String, Object> property(Map<String, Object> object, String name) {
		return asMap(properties(object).get(name));
	}

	private static Map<String, Object> properties(Map<String, Object> object) {
		return asMap(object.get("properties"));
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> asMap(Object value) {
		return (Map<String, Object>) value;
	}
}
