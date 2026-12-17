package com.jobmatcher.llm;

import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.converter.StructuredOutputConverter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.Map;

/**
 * Offers a type's JSON schema and format to the model like {@link BeanOutputConverter} does, with two differences: the
 * answer's text is kept, and a conversion failure becomes a {@link RawAnswer} instead of an exception, so the caller
 * can send the answer back to the model for correction.
 * <p>
 * The schema has its {@code $defs} written out in place of every {@code $ref}. Spring AI puts a type used more than
 * once in {@code $defs} and refers to it with {@code $ref}, but {@code AnthropicChatOptions.Builder.outputSchema}
 * drops {@code $defs} when it passes the schema on, so Anthropic rejects the request with "Reference to non-existent
 * definition". Recursive types are not supported.
 *
 * @param <T> the requested type
 */
public final class RawAnswerConverter<T> implements StructuredOutputConverter<RawAnswer<T>> {

	private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

	private static final String DEFS = "$defs";

	private static final String REF = "$ref";

	private static final String DEFS_PREFIX = "#/$defs/";

	private final BeanOutputConverter<T> converter;

	private final String jsonSchema;

	public RawAnswerConverter(Class<T> type) {
		this.converter = new BeanOutputConverter<>(type);
		this.jsonSchema = inlineDefinitions(converter.getJsonSchema());
	}

	@Override
	public String getFormat() {
		return converter.getFormat();
	}

	@Override
	public String getJsonSchema() {
		return jsonSchema;
	}

	@Override
	public RawAnswer<T> convert(String text) {
		try {
			return new RawAnswer<>(text, converter.convert(text), null);
		}
		catch (RuntimeException ex) {
			String reason = ex.getMessage() == null ? ex.getClass().getSimpleName()
					: ex.getMessage().lines().findFirst().orElse(ex.getClass().getSimpleName());
			return new RawAnswer<>(text, null, "could not be read as the requested JSON object: " + reason);
		}
	}

	static String inlineDefinitions(String schema) {
		JsonNode root = JSON_MAPPER.readTree(schema);
		JsonNode defs = root.get(DEFS);
		if (defs == null) {
			return schema;
		}
		return inline(root, defs).toString();
	}

	private static JsonNode inline(JsonNode node, JsonNode defs) {
		if (node instanceof ObjectNode object) {
			ObjectNode result = JSON_MAPPER.createObjectNode();
			JsonNode ref = object.get(REF);
			if (ref != null) {
				String name = ref.asString().substring(DEFS_PREFIX.length());
				JsonNode definition = defs.get(name);
				if (definition == null) {
					throw new IllegalArgumentException("Schema refers to a missing definition: " + ref.asString());
				}
				result.setAll((ObjectNode) inline(definition, defs));
			}
			for (Map.Entry<String, JsonNode> entry : object.properties()) {
				if (!entry.getKey().equals(REF) && !entry.getKey().equals(DEFS)) {
					result.set(entry.getKey(), inline(entry.getValue(), defs));
				}
			}
			return result;
		}
		if (node instanceof ArrayNode array) {
			ArrayNode result = JSON_MAPPER.createArrayNode();
			array.forEach(item -> result.add(inline(item, defs)));
			return result;
		}
		return node;
	}
}
