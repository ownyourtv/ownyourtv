package com.ownyourtv.setup;

import java.io.Closeable;
import java.io.IOException;

/**
 * A shell on the TV, as the computer route's {@code adb shell} gives it: one command line at a time, its exit code and
 * its two outputs. {@link DadbShell} is the real one (the TV's own ADB on 127.0.0.1); the tests use scripted fakes.
 * {@link HomeSetupRun} and {@link TvFactsReader} only run commands through it; opening and closing the connection is
 * the host's.
 */
public interface Shell extends Closeable {
    /**
     * Runs {@code command} in the TV's shell ({@code sh -c}) and waits for it to end.
     *
     * @throws IOException when the connection failed, was closed or cancelled, or the TV did not answer in time; the
     *                     command may or may not have run
     */
    Result run(String command) throws IOException;

    /** Closes the connection; never throws. A closed shell runs nothing more. */
    @Override
    void close();

    /** What a command answered. Immutable. */
    final class Result {
        private final int exitCode;
        private final String output;
        private final String errorOutput;

        public Result(int exitCode, String output, String errorOutput) {
            this.exitCode = exitCode;
            this.output = output == null ? "" : output;
            this.errorOutput = errorOutput == null ? "" : errorOutput;
        }

        /** The command line's exit code: the last command's, as {@code sh} gives it. */
        public int exitCode() {
            return exitCode;
        }

        /** Standard output, as the TV sent it (line ends included). */
        public String output() {
            return output;
        }

        /** Standard error. */
        public String errorOutput() {
            return errorOutput;
        }

        @Override
        public String toString() {
            // Never the output: it may hold more than package names.
            return "Shell.Result{exit " + exitCode + ", " + output.length() + " + " + errorOutput.length() + " chars}";
        }
    }
}
