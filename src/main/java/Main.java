import java.util.Scanner;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.io.File;
import java.io.PrintStream;
import java.io.FileOutputStream;

public class Main {
    static class Job {
        int id;
        Process process;
        String command;
        String status; 

        Job(int id, Process process, String command) {
            this.id = id;
            this.process = process;
            this.command = command;
            this.status = "Running";
        }
    }

    private static final List<Job> jobTable = new ArrayList<>();
    private static final List<String> BUILTINS = Arrays.asList("exit", "echo", "type", "pwd", "cd", "jobs", "fg", "bg");

    private static int getNextAvailableJobId() {
        int id = 1;
        while (true) {
            boolean idInUse = false;
            for (Job job : jobTable) {
                if (job.id == id) { idInUse = true; break; }
            }
            if (!idInUse) return id;
            id++;
        }
    }

    private static String getJobIndicator(Job targetJob) {
        if (jobTable.isEmpty()) return " ";
        int idx = jobTable.indexOf(targetJob);
        if (idx == jobTable.size() - 1) return "+";
        else if (idx == jobTable.size() - 2) return "-";
        return " ";
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("--run-builtin")) {
            String[] builtinArgs = Arrays.copyOfRange(args, 1, args.length);
            System.exit(executeBuiltinInProcess(builtinArgs));
        }

        Scanner scanner = new Scanner(System.in);
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;

        while (true) {
            System.setOut(originalOut);
            System.setErr(originalErr);

            reapAndNotifyPassive();

            System.out.print("$ ");
            if (!scanner.hasNextLine()) break;
            String input = scanner.nextLine().trim();
            
            if (input.isEmpty()) continue;

            List<String> partsList = parseArguments(input);
            if (partsList.isEmpty()) continue;

            boolean isBackground = false;
            if (partsList.get(partsList.size() - 1).equals("&")) {
                isBackground = true;
                partsList.remove(partsList.size() - 1);
            }

            if (partsList.isEmpty()) continue;

            // Multi-command pipeline validation and routing
            if (partsList.contains("|")) {
                handleMultiPipeline(partsList);
                continue;
            }

            // Handle Standard Single-Command Redirection
            String redirectFile = null;
            String redirectErrFile = null;
            boolean appendOut = false;
            boolean appendErr = false;
            
            int redirectIndex = -1;
            for (int i = 0; i < partsList.size(); i++) {
                String token = partsList.get(i);
                if (token.equals(">") || token.equals("1>")) {
                    if (i + 1 < partsList.size()) { redirectFile = partsList.get(i + 1); appendOut = false; redirectIndex = i; break; }
                } else if (token.equals(">>") || token.equals("1>>")) {
                    if (i + 1 < partsList.size()) { redirectFile = partsList.get(i + 1); appendOut = true; redirectIndex = i; break; }
                } else if (token.equals("2>")) {
                    if (i + 1 < partsList.size()) { redirectErrFile = partsList.get(i + 1); appendErr = false; redirectIndex = i; break; }
                } else if (token.equals("2>>")) {
                    if (i + 1 < partsList.size()) { redirectErrFile = partsList.get(i + 1); appendErr = true; redirectIndex = i; break; }
                }
            }

            if (redirectIndex != -1) {
                partsList.remove(redirectIndex + 1);
                partsList.remove(redirectIndex);
            }

            String[] parts = partsList.toArray(new String[0]);
            String command = parts[0];

            if (redirectFile != null) {
                File file = redirectFile.startsWith("/") ? new File(redirectFile) : new File(System.getProperty("user.dir"), redirectFile);
                if (file.getParentFile() != null) file.getParentFile().mkdirs();
                System.setOut(new PrintStream(new FileOutputStream(file, appendOut)));
            }
            if (redirectErrFile != null) {
                File file = redirectErrFile.startsWith("/") ? new File(redirectErrFile) : new File(System.getProperty("user.dir"), redirectErrFile);
                if (file.getParentFile() != null) file.getParentFile().mkdirs();
                System.setErr(new PrintStream(new FileOutputStream(file, appendErr)));
            }

            if (BUILTINS.contains(command)) {
                if (command.equals("exit")) {
                    break;
                } else {
                    executeBuiltinDirectly(command, parts);
                }
            } else {
                String fullPath = getExecutablePath(command);
                if (fullPath != null) {
                    ProcessBuilder pb = new ProcessBuilder(parts);
                    pb.directory(new File(System.getProperty("user.dir")));
                    
                    if (redirectFile != null) {
                        File f = redirectFile.startsWith("/") ? new File(redirectFile) : new File(System.getProperty("user.dir"), redirectFile);
                        pb.redirectOutput(appendOut ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
                    } else {
                        pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                    }

                    if (redirectErrFile != null) {
                        File f = redirectErrFile.startsWith("/") ? new File(redirectErrFile) : new File(System.getProperty("user.dir"), redirectErrFile);
                        pb.redirectError(appendErr ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
                    } else {
                        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                    }

                    pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                    Process process = pb.start();

                    int assignedId = getNextAvailableJobId();
                    Job newJob = new Job(assignedId, process, String.join(" ", parts));
                    jobTable.add(newJob);

                    if (isBackground) {
                        originalOut.println("[" + newJob.id + "] " + process.pid());
                    } else {
                        process.waitFor();
                        if (!process.isAlive()) {
                            jobTable.remove(newJob);
                        } else {
                            newJob.status = "Stopped";
                        }
                    }
                } else {
                    System.out.println(command + ": command not found");
                }
            }
        }
    }

    private static void executeBuiltinDirectly(String command, String[] parts) {
        if (command.equals("echo")) {
            System.out.println(String.join(" ", Arrays.copyOfRange(parts, 1, parts.length)));
        } else if (command.equals("type")) {
            if (parts.length > 1) {
                String target = parts[1];
                if (BUILTINS.contains(target)) {
                    System.out.println(target + " is a shell builtin");
                } else {
                    String fullPath = getExecutablePath(target);
                    if (fullPath != null) System.out.println(target + " is " + fullPath);
                    else System.out.println(target + ": not found");
                }
            }
        } else if (command.equals("pwd")) {
            System.out.println(System.getProperty("user.dir"));
        } else if (command.equals("cd")) {
            if (parts.length > 1) {
                String path = parts[1];
                if (path.equals("~")) path = System.getenv("HOME");
                try {
                    File targetDir = path.startsWith("/") ? new File(path).getCanonicalFile() : new File(System.getProperty("user.dir"), path).getCanonicalFile();
                    if (targetDir.exists() && targetDir.isDirectory()) {
                        System.setProperty("user.dir", targetDir.getAbsolutePath());
                    } else {
                        System.err.println("cd: " + parts[1] + ": No such file or directory");
                    }
                } catch (Exception e) {}
            }
        } else if (command.equals("jobs")) {
            updateJobStates();
            for (Job job : jobTable) {
                String indicator = getJobIndicator(job);
                System.out.println("[" + job.id + "]" + indicator + "  " + job.status + "                 " + job.command + (job.status.equals("Running") ? " &" : ""));
            }
            jobTable.removeIf(job -> job.status.equals("Done") || job.status.equals("Terminated"));
        }
    }

    private static int executeBuiltinInProcess(String[] parts) {
        String command = parts[0];
        if (command.equals("echo")) {
            System.out.println(String.join(" ", Arrays.copyOfRange(parts, 1, parts.length)));
        } else if (command.equals("type")) {
            if (parts.length > 1) {
                String target = parts[1];
                if (BUILTINS.contains(target)) {
                    System.out.println(target + " is a shell builtin");
                } else {
                    String fullPath = getExecutablePath(target);
                    if (fullPath != null) System.out.println(target + " is " + fullPath);
                    else System.out.println(target + ": not found");
                }
            }
        } else if (command.equals("pwd")) {
            System.out.println(System.getProperty("user.dir"));
        }
        return 0;
    }

    private static ProcessBuilder createProcessBuilderForStage(List<String> commandParts) {
        String baseCmd = commandParts.get(0);
        if (BUILTINS.contains(baseCmd)) {
            String javaHome = System.getProperty("java.home");
            String javaBin = javaHome + File.separator + "bin" + File.separator + "java";
            String classpath = System.getProperty("java.class.path");
            
            List<String> wrapperArgs = new ArrayList<>(Arrays.asList(javaBin, "-cp", classpath, "Main", "--run-builtin"));
            wrapperArgs.addAll(commandParts);
            return new ProcessBuilder(wrapperArgs);
        } else {
            return new ProcessBuilder(commandParts);
        }
    }

    private static void handleMultiPipeline(List<String> partsList) throws Exception {
        // 1. Segment partsList into an arbitrary count of distinct pipeline stages
        List<List<String>> stages = new ArrayList<>();
        List<String> currentStage = new ArrayList<>();
        
        for (String token : partsList) {
            if (token.equals("|")) {
                if (!currentStage.isEmpty()) {
                    stages.add(currentStage);
                    currentStage = new ArrayList<>();
                }
            } else {
                currentStage.add(token);
            }
        }
        if (!currentStage.isEmpty()) {
            stages.add(currentStage);
        }

        if (stages.isEmpty()) return;

        // 2. Parse out any file redirection parameters bound to the very last pipeline stage
        List<String> lastStage = stages.get(stages.size() - 1);
        String redirectFile = null;
        String redirectErrFile = null;
        boolean appendOut = false;
        boolean appendErr = false;
        
        int redirectIndex = -1;
        for (int i = 0; i < lastStage.size(); i++) {
            String token = lastStage.get(i);
            if (token.equals(">") || token.equals("1>")) {
                if (i + 1 < lastStage.size()) { redirectFile = lastStage.get(i + 1); appendOut = false; redirectIndex = i; break; }
            } else if (token.equals(">>") || token.equals("1>>")) {
                if (i + 1 < lastStage.size()) { redirectFile = lastStage.get(i + 1); appendOut = true; redirectIndex = i; break; }
            } else if (token.equals("2>")) {
                if (i + 1 < lastStage.size()) { redirectErrFile = lastStage.get(i + 1); appendErr = false; redirectIndex = i; break; }
            } else if (token.equals("2>>")) {
                if (i + 1 < lastStage.size()) { redirectErrFile = lastStage.get(i + 1); appendErr = true; redirectIndex = i; break; }
            }
        }

        if (redirectIndex != -1) {
            lastStage.remove(redirectIndex + 1);
            lastStage.remove(redirectIndex);
        }

        // 3. Verify executable availability across all stages
        List<ProcessBuilder> pbs = new ArrayList<>();
        for (List<String> stageArgs : stages) {
            String cmd = stageArgs.get(0);
            if (!BUILTINS.contains(cmd) && getExecutablePath(cmd) == null) {
                System.out.println(cmd + ": command not found");
                return;
            }
            ProcessBuilder pb = createProcessBuilderForStage(stageArgs);
            pb.directory(new File(System.getProperty("user.dir")));
            pbs.add(pb);
        }

        // 4. Link standard pipeline redirection states uniformly
        pbs.get(0).redirectInput(ProcessBuilder.Redirect.INHERIT);
        for (int i = 0; i < pbs.size(); i++) {
            pbs.get(i).redirectError(ProcessBuilder.Redirect.INHERIT);
        }

        // Apply tail redirection constraints onto the final element in the chain
        ProcessBuilder finalPb = pbs.get(pbs.size() - 1);
        if (redirectFile != null) {
            File f = redirectFile.startsWith("/") ? new File(redirectFile) : new File(System.getProperty("user.dir"), redirectFile);
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            finalPb.redirectOutput(appendOut ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
        } else {
            finalPb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        }

        if (redirectErrFile != null) {
            File f = redirectErrFile.startsWith("/") ? new File(redirectErrFile) : new File(System.getProperty("user.dir"), redirectErrFile);
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            finalPb.redirectError(appendErr ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
        }

        // 5. Build and launch the multi-stage system process pipeline pipeline
        List<Process> pipeline = ProcessBuilder.startPipeline(pbs);

        for (Process p : pipeline) {
            p.waitFor();
        }
    }

    private static void updateJobStates() {
        for (Job job : jobTable) {
            if (!job.process.isAlive() && job.status.equals("Running")) {
                try {
                    job.status = (job.process.exitValue() == 0) ? "Done" : "Terminated";
                } catch (IllegalThreadStateException e) {}
            }
        }
    }

    private static void reapAndNotifyPassive() {
        List<Job> jobsToRemove = new ArrayList<>();
        for (Job job : jobTable) {
            if (!job.process.isAlive()) {
                if (job.status.equals("Running")) {
                    try {
                        job.status = (job.process.exitValue() == 0) ? "Done" : "Terminated";
                    } catch (IllegalThreadStateException e) { continue; }
                }
                if (job.status.equals("Done") || job.status.equals("Terminated")) {
                    String indicator = getJobIndicator(job);
                    System.out.println("[" + job.id + "]" + indicator + "  " + job.status + "                 " + job.command + (job.status.equals("Terminated") ? " &" : ""));
                    jobsToRemove.add(job);
                }
            }
        }
        jobTable.removeAll(jobsToRemove);
    }

    private static List<String> parseArguments(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder currentToken = new StringBuilder();
        char inQuote = 0; 
        boolean explicitToken = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '\\') {
                if (inQuote == 0) {
                    if (i + 1 < input.length()) { currentToken.append(input.charAt(++i)); explicitToken = true; }
                } else if (inQuote == '"') {
                    if (i + 1 < input.length()) {
                        char next = input.charAt(i + 1);
                        if (next == '"' || next == '\\' || next == '$') { currentToken.append(next); i++; }
                        else currentToken.append(c);
                    } else { currentToken.append(c); }
                } else { currentToken.append(c); }
            } else if (inQuote == 0) {
                if (c == '\'' || c == '"') {
                    inQuote = c;
                    explicitToken = true;
                } else if (Character.isWhitespace(c)) {
                    if (currentToken.length() > 0 || explicitToken) {
                        tokens.add(currentToken.toString());
                        currentToken.setLength(0);
                        explicitToken = false;
                    }
                } else {
                    currentToken.append(c);
                }
            } else {
                if (c == inQuote) inQuote = 0;
                else currentToken.append(c);
            }
        }
        if (currentToken.length() > 0 || explicitToken) {
            tokens.add(currentToken.toString());
        }
        return tokens;
    }

    private static String getExecutablePath(String command) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) return null;
        for (String dir : pathEnv.split(":")) {
            File file = new File(dir, command);
            if (file.exists() && file.canExecute()) return file.getAbsolutePath();
        }
        return null;
    }
}