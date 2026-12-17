package com.jobmatcher.experiment;

import com.jobmatcher.eval.FieldAccuracyReport;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The folder of one experiment run, {@code target/experiments/<yyyy-MM-dd-HHmm>/}:
 * <ul>
 * <li>{@code parses.jsonl}: one {@link ParseRecord} per line, appended as soon as the parse is done, so an
 * interrupted run keeps what it did. A retried parse is appended again; {@link #read} keeps the last line of each.</li>
 * <li>{@code <variant>-run<N>.md}: the field accuracy report of each run of each variant.</li>
 * <li>{@code summary.md}: the tables of the three experiments, see {@link ExperimentSummary}.</li>
 * <li>{@code run.md}: how the run was made and what it cost, see {@link RunInfo}.</li>
 * </ul>
 */
public final class ExperimentResults {

	public static final Path ROOT = Path.of("target/experiments");

	public static final String PARSES = "parses.jsonl";

	private static final DateTimeFormatter FOLDER_NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final Path folder;

	private ExperimentResults(Path folder) {
		this.folder = folder;
	}

	/**
	 * Creates the folder of a run that starts at {@code start}. A second run in the same minute gets a suffix
	 * ({@code -2}, {@code -3}, ...) instead of writing into the first one's folder.
	 */
	public static ExperimentResults create(Path root, LocalDateTime start) {
		String name = FOLDER_NAME.format(start);
		Path folder = root.resolve(name);
		for (int suffix = 2; Files.exists(folder); suffix++) {
			folder = root.resolve(name + "-" + suffix);
		}
		try {
			Files.createDirectories(folder);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not create " + folder, ex);
		}
		return new ExperimentResults(folder);
	}

	public Path folder() {
		return folder;
	}

	/** Appends the record to {@code parses.jsonl}. */
	public void append(ParseRecord record) {
		write(folder.resolve(PARSES), JSON.writeValueAsString(record) + "\n", StandardOpenOption.CREATE,
				StandardOpenOption.APPEND);
	}

	/**
	 * Reads a {@code parses.jsonl}, keeping the last line for each variant, run and vacancy, in the order they first
	 * appear.
	 */
	public static List<ParseRecord> read(Path parses) {
		Map<String, ParseRecord> records = new LinkedHashMap<>();
		try {
			for (String line : Files.readAllLines(parses, StandardCharsets.UTF_8)) {
				if (!line.isBlank()) {
					ParseRecord record = JSON.readValue(line, ParseRecord.class);
					records.put(record.variant() + "|" + record.run() + "|" + record.vacancy(), record);
				}
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not read " + parses, ex);
		}
		return List.copyOf(records.values());
	}

	/** Writes {@code <variant>-run<N>.md} for every variant and run in the records. */
	public void writeFieldReports(List<ParseRecord> records) {
		Map<String, FieldAccuracyReport> reports = new TreeMap<>();
		for (ParseRecord record : records) {
			FieldAccuracyReport report = reports.computeIfAbsent(record.variant() + "-run" + record.run(),
					name -> new FieldAccuracyReport());
			if (record.comparison() != null) {
				report.add(record.vacancy(), record.comparison());
			}
			else {
				report.addFailure(record.vacancy(), failure(record));
			}
		}
		reports.forEach((name, report) -> report.writeTo(folder.resolve(name + ".md")));
	}

	public void writeSummary(ExperimentSummary summary) {
		write(folder.resolve("summary.md"), summary.toMarkdown());
	}

	public void writeRunInfo(RunInfo info) {
		write(folder.resolve("run.md"), info.toMarkdown());
	}

	private static String failure(ParseRecord record) {
		if (record.apiError() != null) {
			return "API error: " + record.apiError();
		}
		return record.attempts().isEmpty() ? "no attempt"
				: "invalid answer: " + String.join("; ", record.attempts().getLast().errors());
	}

	private static void write(Path file, String text, StandardOpenOption... options) {
		try {
			Files.writeString(file, text, StandardCharsets.UTF_8, options);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not write " + file, ex);
		}
	}
}
