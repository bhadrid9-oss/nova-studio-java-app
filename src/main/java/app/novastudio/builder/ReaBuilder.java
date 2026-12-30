package app.novastudio.builder;

import app.novastudio.bots.Bot;
import app.novastudio.sandbox.Sandbox;
import app.novastudio.util.ProcessRunner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Adapter for the user's recreation tool ("REA"). Its CLI is not standardized,
 * so the binary and argument template are configurable:
 *   NOVA_REA=/path/to/rea
 *   NOVA_REA_ARGS=--workspace,{workspace},{request}
 * Placeholders are substituted without a shell, so requests cannot inject flags.
 */
public final class ReaBuilder implements Builder {
    private final String command;
    private final List<String> argsTemplate;

    public ReaBuilder() {
        String env = System.getenv("NOVA_REA");
        this.command = (env == null || env.isBlank()) ? "rea" : env.trim();
        String args = System.getenv("NOVA_REA_ARGS");
        if (args == null || args.isBlank()) {
            this.argsTemplate = List.of("--workspace", "{workspace}", "{request}");
        } else {
            this.argsTemplate = List.of(args.split(",")).stream().map(String::trim).toList();
        }
    }

    @Override public String name() { return "REA"; }

    @Override
    public boolean available() {
        if (command.contains("/")) return Files.isExecutable(Path.of(command));
        return ProcessRunner.onPath(command);
    }

    @Override
    public Result build(Bot bot, Sandbox sandbox, String request) throws BuilderException {
        if (!available()) {
            throw new BuilderException("REA is not installed or NOVA_REA is not set. "
                    + "Install your recreation tool or use the sandbox tools directly.");
        }
        if (request == null || request.isBlank()) throw new BuilderException("Empty build request");
        List<String> argv = new ArrayList<>();
        argv.add(command);
        for (String arg : argsTemplate) {
            argv.add(arg.replace("{workspace}", sandbox.workspace().toAbsolutePath().toString())
                    .replace("{request}", request));
        }
        ProcessRunner.Result result = ProcessRunner.run(argv, sandbox.workspace(),
                Map.of("NOVA_BOT", bot.slug()), Duration.ofMinutes(45));
        String output = result.combined();
        if (output.length() > 60_000) output = output.substring(0, 60_000) + "\n…(truncated)";
        if (!result.ok()) {
            throw new BuilderException("REA exited " + result.exitCode() + (result.timedOut() ? " (timeout)" : "")
                    + ": " + output);
        }
        Path artifact = sandbox.workspace();
        return new Result(true, output, artifact.toString());
    }
}
