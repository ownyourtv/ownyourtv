package com.ownyourtv.setup;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * A hand-written stand-in for the TV's shell: it records every command line in order and answers through a function
 * the test sets, which may throw to play a broken connection. After {@link #breakAfter(int)} commands every further
 * one fails, as a connection lost at that point would.
 */
final class ScriptedShell implements Shell {
    final List<String> commands = new ArrayList<>();
    private Function<String, String> answers;
    private int breakAfter = Integer.MAX_VALUE;
    boolean closed;
    /** Commands that end with exit code 1 and print nothing: asked, not answered. */
    final Set<String> failing = new HashSet<>();

    ScriptedShell(Function<String, String> answers) {
        this.answers = answers;
    }

    void answers(Function<String, String> next) {
        answers = next;
    }

    /** Once {@code n} commands have run, every further one fails; 0 fails the first. */
    void breakAfter(int n) {
        breakAfter = n;
    }

    @Override
    public Result run(String command) throws IOException {
        if (closed) throw new IOException("closed");
        if (commands.size() >= breakAfter) {
            commands.add("(lost) " + command);
            throw new IOException("connection lost");
        }
        commands.add(command);
        if (failing.contains(command)) return new Result(1, "", "cmd: failure\n");
        String out = answers.apply(command);
        if (out == null) throw new IOException("no answer");
        return new Result(0, out, "");
    }

    @Override
    public void close() {
        closed = true;
    }
}
