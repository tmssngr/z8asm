import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

import org.junit.*;
import org.junit.rules.*;

import static org.junit.Assert.*;

public class MainTest {

	@Rule
	public final TemporaryFolder temporaryFolder = new TemporaryFolder();

	@Test
	public void testWritesDefaultBinary() throws Exception {
		final Path input = writeFile("rom.asm", ".data %ff %31\n");
		assertSuccess(run(input.toString()));
		assertArrayEquals(new byte[] {(byte)0xff, 0x31}, Files.readAllBytes(path("rom.bin")));
	}

	@Test
	public void testWritesSelectedFormatsAndMultipleInputs() throws Exception {
		final Path first = writeFile("first.asm", "start:\njr start\n");
		final Path second = writeFile("second.asm", "begin:\njr begin\n");
		final Path output = Files.createDirectory(path("out"));

		assertSuccess(run("--ascii", "--labels", "--output=" + output, first.toString(), second.toString()));
		assertText("0000  8b fe\n", output.resolve("first.ascii"));
		assertText("0000 start\n", output.resolve("first.labels"));
		assertText("0000  8b fe\n", output.resolve("second.ascii"));
		assertText("0000 begin\n", output.resolve("second.labels"));
		assertFalse("Unselected binary output was written", Files.exists(output.resolve("first.bin")));
		assertFalse("Unselected binary output was written", Files.exists(output.resolve("second.bin")));
	}

	@Test
	public void testLabelsOnly() throws Exception {
		final Path input = writeFile("rom.asm", "start:\njr start\n");

		assertSuccess(run("--labels", input.toString()));
		assertText("0000 start\n", path("rom.labels"));
		assertFalse("--labels unexpectedly wrote binary output", Files.exists(path("rom.bin")));
	}

	@Test
	public void testUsesExplicitOutputFile() throws Exception {
		final Path input = writeFile("source.asm", "ret");
		final Path output = path("named.bin");

		assertSuccess(run("--output=" + output, input.toString()));
		assertArrayEquals(new byte[] {(byte)0xaf}, Files.readAllBytes(output));
	}

	@Test
	public void testReportsUsageErrors() throws Exception {
		record UsageCase(List<String> args, String message) {}
		final List<String> failures = new ArrayList<>();
		for (UsageCase test : List.of(
				new UsageCase(List.of(), "asm-file missing"),
				new UsageCase(List.of("--unknown", "source.asm"), "unknown option"),
				new UsageCase(List.of("--output="), "--output needs a path"))) {
			final RunResult result = run(test.args().toArray(String[]::new));
			if (result.exitCode() != 2 || !result.stderr().contains(test.message())) {
				failures.add(test.args() + ": expected exit code 2 and stderr containing '" + test.message() + "', got " + result);
			}
		}
		final RunResult help = run("--help");
		if (help.exitCode() != 0 || !help.stdout().contains("Usage:")) {
			failures.add("--help: expected successful usage output on stdout, got " + help);
		}
		assertTrue(String.join("\n", failures), failures.isEmpty());
	}

	@Test
	public void testDoesNotWritePartialResultsAfterAssemblyError() throws Exception {
		final Path first = writeFile("first.asm", "nop");
		final Path second = writeFile("second.asm", "jp missing");

		final RunResult result = run(first.toString(), second.toString());
		assertEquals(result.toString(), 1, result.exitCode());
		assertTrue(result.stderr(), result.stderr().contains("No target 'missing' found"));
		assertFalse("The first result was written before the second input failed", Files.exists(path("first.bin")));
	}

	@Test
	public void testRejectsOutputCollisions() throws Exception {
		Files.createDirectory(path("left"));
		Files.createDirectory(path("right"));
		final Path left = writeFile("left/same.asm", "nop");
		final Path right = writeFile("right/same.asm", "ret");
		final Path output = Files.createDirectory(path("out"));

		final RunResult result = run("--output=" + output, left.toString(), right.toString());
		assertEquals(result.toString(), 2, result.exitCode());
		assertTrue(result.stderr(), result.stderr().contains("multiple outputs map"));
		assertFalse("A file was written despite an output collision", Files.exists(output.resolve("same.bin")));
	}

	@Test
	public void testRejectsOverwritingInput() throws Exception {
		final Path input = writeFile("source.asm", "nop");

		final RunResult result = run("--output=" + input, input.toString());
		assertEquals(result.toString(), 2, result.exitCode());
		assertTrue(result.stderr(), result.stderr().contains("would overwrite an input file"));
		assertText("nop", input);
	}

	@Test
	public void testWritesWarningsToStdout() throws Exception {
		final Path input = writeFile("source.asm", "jp target\ntarget:\nret");

		final RunResult result = run(input.toString());
		assertEquals(result.toString(), 0, result.exitCode());
		assertEquals("", result.stderr());
		assertTrue(result.stdout(), result.stdout().contains("jp could be jr"));
	}

	@Test
	public void testHonorsOptionTerminator() throws Exception {
		writeFile("--ascii", "nop");
		writeFile("--source.asm", "ret");

		assertSuccess(run("--", "--ascii", "--source.asm"));
		assertArrayEquals(new byte[] {(byte)0xff}, Files.readAllBytes(path("--ascii.bin")));
		assertArrayEquals(new byte[] {(byte)0xaf}, Files.readAllBytes(path("--source.bin")));
		assertFalse("--ascii after -- was interpreted as an option", Files.exists(path("--source.ascii")));
	}

	private Path path(String name) {
		return temporaryFolder.getRoot().toPath().resolve(name);
	}

	private Path writeFile(String name, String text) throws IOException {
		return Files.writeString(path(name), text);
	}

	private static void assertText(String expected, Path file) throws IOException {
		assertEquals(file.toString(), expected, Files.readString(file).replace("\r\n", "\n"));
	}

	private static void assertSuccess(RunResult result) {
		assertEquals(result.toString(), 0, result.exitCode());
		assertEquals("", result.stdout());
		assertEquals("", result.stderr());
	}

	private RunResult run(String... args) throws Exception {
		// Resolve the classpath before switching the child process to its temporary directory.
		final List<String> classPath = new ArrayList<>();
		for (String entry : System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator))) {
			classPath.add(Path.of(entry).toAbsolutePath().toString());
		}
		final List<String> command = new ArrayList<>(List.of(
				Path.of(System.getProperty("java.home"), "bin", "java").toString(),
				"-Dfile.encoding=UTF-8", "-cp", String.join(File.pathSeparator, classPath), Main.class.getName()));
		command.addAll(Arrays.asList(args));

		final Path stdout = Files.createTempFile(temporaryFolder.getRoot().toPath(), "stdout-", ".txt");
		final Path stderr = Files.createTempFile(temporaryFolder.getRoot().toPath(), "stderr-", ".txt");
		final Process process = new ProcessBuilder(command)
				.directory(temporaryFolder.getRoot())
				.redirectOutput(stdout.toFile())
				.redirectError(stderr.toFile())
				.start();
		try {
			process.getOutputStream().close();
			assertTrue("CLI timed out: " + Arrays.toString(args), process.waitFor(10, TimeUnit.SECONDS));
			return new RunResult(process.exitValue(), Files.readString(stdout), Files.readString(stderr));
		}
		finally {
			if (process.isAlive()) {
				process.destroyForcibly().waitFor();
			}
		}
	}

	private record RunResult(int exitCode, String stdout, String stderr) {}
}
