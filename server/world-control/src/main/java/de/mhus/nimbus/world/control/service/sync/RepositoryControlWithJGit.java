package de.mhus.nimbus.world.control.service.sync;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.RebaseCommand;
import org.eclipse.jgit.api.ResetCommand;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.transport.PushResult;
import org.eclipse.jgit.transport.RemoteRefUpdate;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.springframework.stereotype.Service;

/**
 * Git repository control implementation using JGit.
 * Provides robust Git operations with hard reset strategy for data safety.
 */
@Service
@Slf4j
public class RepositoryControlWithJGit implements RepositoryControl {

    @Override
    public void initOrClone(Path localPath, String repositoryUrl, String branch, String username, String password)
            throws IOException {
        if (isGitRepository(localPath)) {
            log.info("Git repository already exists: {}", localPath);
            return;
        }

        if (repositoryUrl != null && !repositoryUrl.isBlank()) {
            // Clone repository
            log.info("Cloning repository: {} to {}", repositoryUrl, localPath);
            try {
                var cloneCommand = Git.cloneRepository()
                        .setURI(repositoryUrl)
                        .setDirectory(localPath.toFile())
                        .setCloneAllBranches(false);

                if (branch != null && !branch.isBlank()) {
                    cloneCommand.setBranch(branch);
                }

                if (username != null && !username.isBlank() && password != null) {
                    cloneCommand.setCredentialsProvider(new UsernamePasswordCredentialsProvider(username, password));
                }

                try (Git git = cloneCommand.call()) { // NOPMD: closing the resource is the point
                    log.info("Repository cloned successfully: {}", localPath);
                }
            } catch (GitAPIException e) {
                throw new IOException("Failed to clone repository: " + e.getMessage(), e);
            }
        } else if (Files.exists(localPath)) {
            // Initialize existing directory as git repo
            log.info("Initializing git repository: {}", localPath);
            try {
                try (Git git = Git.init().setDirectory(localPath.toFile()).call()) {
                    log.info(
                            "Git repository initialized: {}",
                            git.getRepository().getDirectory());
                }
            } catch (GitAPIException e) {
                throw new IOException("Failed to initialize repository: " + e.getMessage(), e);
            }
        } else {
            throw new IOException("Cannot init/clone: path doesn't exist and no repositoryUrl provided");
        }
    }

    @Override
    public void pull(Path localPath, String username, String password) throws IOException {
        log.info("Pulling from remote: {}", localPath);

        try (Git git = openRepository(localPath)) {
            // A rebase which was interrupted or left behind by a conflict leaves no branch checked out
            abortRebase(git);

            // Reset hard to clean state
            resetHard(localPath);

            if (git.remoteList().call().isEmpty()) {
                log.info("No remote configured, nothing to pull from: {}", localPath);
                return;
            }

            // Then: pull with rebase
            var pullCommand = git.pull().setRebase(true);

            if (username != null && !username.isBlank() && password != null) {
                pullCommand.setCredentialsProvider(new UsernamePasswordCredentialsProvider(username, password));
            }

            var result = pullCommand.call();

            if (!result.isSuccessful()) {
                abortRebase(git);
                throw new IOException(
                        "Failed to pull, the local and the remote changes do not fit together: " + result);
            }
            log.info("Pull successful: {}", localPath);
        } catch (GitAPIException e) {
            throw new IOException("Failed to pull: " + e.getMessage(), e);
        }
    }

    /** Returns to the branch and its commits before the rebase. */
    private void abortRebase(Git git) throws GitAPIException {
        if (git.getRepository().getRepositoryState().isRebasing()) {
            log.warn("Aborting rebase: {}", git.getRepository().getDirectory());
            git.rebase().setOperation(RebaseCommand.Operation.ABORT).call();
        }
    }

    @Override
    public void commitAndPush(Path localPath, String message, String username, String password) throws IOException {
        log.info("Committing and pushing: {}", localPath);

        try (Git git = openRepository(localPath)) {
            // Add all changes
            git.add().addFilepattern(".").call();

            if (git.status().call().isClean()) {
                log.info("No changes to commit: {}", localPath);
            } else {
                git.commit().setMessage(message).setAllowEmpty(false).call();
                log.info("Changes committed: {}", localPath);
            }

            if (git.remoteList().call().isEmpty()) {
                log.info("No remote configured, nothing to push to: {}", localPath);
                return;
            }
            if (!hasUnpushedCommits(git)) {
                log.info("Nothing to push: {}", localPath);
                return;
            }

            push(git, username, password);
            log.info("Changes pushed to remote: {}", localPath);

        } catch (GitAPIException e) {
            throw new IOException("Failed to commit/push: " + e.getMessage(), e);
        }
    }

    /**
     * Compares HEAD with the last known state of the remote branch.
     */
    private boolean hasUnpushedCommits(Git git) throws IOException {
        // PMD: closing the Git object also closes the underlying Repository
        @SuppressWarnings("PMD.CloseResource")
        Repository repo = git.getRepository();
        ObjectId head = repo.resolve(Constants.HEAD);
        if (head == null) {
            return false;
        }
        ObjectId remoteHead =
                repo.resolve(Constants.R_REMOTES + Constants.DEFAULT_REMOTE_NAME + "/" + repo.getBranch());
        if (remoteHead == null) {
            return true;
        }
        try (RevWalk walk = new RevWalk(repo)) {
            return !walk.isMergedInto(walk.parseCommit(head), walk.parseCommit(remoteHead));
        }
    }

    /**
     * Pushes the current branch. JGit reports a rejected push only in the result, not as an exception.
     */
    private void push(Git git, String username, String password) throws IOException, GitAPIException {
        String branch = git.getRepository().getFullBranch();
        if (branch == null || !branch.startsWith(Constants.R_HEADS)) {
            throw new IOException("No branch checked out, cannot push");
        }

        var pushCommand = git.push().add(branch);
        if (username != null && !username.isBlank() && password != null) {
            pushCommand.setCredentialsProvider(new UsernamePasswordCredentialsProvider(username, password));
        }

        for (PushResult result : pushCommand.call()) {
            for (RemoteRefUpdate update : result.getRemoteUpdates()) {
                if (update.getStatus() != RemoteRefUpdate.Status.OK
                        && update.getStatus() != RemoteRefUpdate.Status.UP_TO_DATE) {
                    throw new IOException(String.format(
                                    "Push of %s rejected: %s %s %s",
                                    branch,
                                    update.getStatus(),
                                    StringUtils.defaultString(update.getMessage()),
                                    result.getMessages())
                            .trim());
                }
            }
        }
    }

    @Override
    public void resetHard(Path localPath) throws IOException {
        log.info("Resetting repository to HEAD (hard): {}", localPath);

        try (Git git = openRepository(localPath)) {
            git.reset().setMode(ResetCommand.ResetType.HARD).setRef("HEAD").call();

            log.info("Repository reset successful: {}", localPath);
        } catch (GitAPIException e) {
            throw new IOException("Failed to reset repository: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean isGitRepository(Path localPath) {
        if (!Files.exists(localPath)) {
            return false;
        }

        File gitDir = localPath.resolve(".git").toFile();
        return gitDir.exists() && gitDir.isDirectory();
    }

    @Override
    public String validate(Path localPath, String repositoryUrl, String username, String password) {
        StringBuilder result = new StringBuilder();

        // Check if path exists
        if (!Files.exists(localPath)) {
            result.append("❌ Local path does not exist: ").append(localPath).append("\n");
        } else {
            result.append("✅ Local path exists: ").append(localPath).append("\n");
        }

        // Check if it's a git repository
        if (isGitRepository(localPath)) {
            result.append("✅ Valid Git repository\n");

            // Try to get repository info
            try (Git git = openRepository(localPath)) {
                // PMD: closing the Git object also closes the underlying Repository
                @SuppressWarnings("PMD.CloseResource")
                Repository repo = git.getRepository();
                String branch = repo.getBranch();
                result.append("✅ Current branch: ").append(branch).append("\n");

                // Check remote
                var remotes = git.remoteList().call();
                if (remotes.isEmpty()) {
                    result.append("⚠️  No remote configured\n");
                } else {
                    result.append("✅ Remotes configured: ")
                            .append(remotes.size())
                            .append("\n");
                    remotes.forEach(remote -> result.append("   - ")
                            .append(remote.getName())
                            .append(": ")
                            .append(remote.getURIs())
                            .append("\n"));
                }

                // Test fetch (doesn't download, just checks connectivity)
                if (!remotes.isEmpty()) {
                    try {
                        var fetchCommand = git.fetch();
                        if (username != null && !username.isBlank() && password != null) {
                            fetchCommand.setCredentialsProvider(
                                    new UsernamePasswordCredentialsProvider(username, password));
                        }
                        fetchCommand.setDryRun(true).call();
                        result.append("✅ Remote connectivity OK\n");
                    } catch (Exception e) {
                        result.append("❌ Remote connectivity failed: ")
                                .append(e.getMessage())
                                .append("\n");
                    }
                }

            } catch (Exception e) {
                result.append("❌ Failed to read repository info: ")
                        .append(e.getMessage())
                        .append("\n");
            }
        } else {
            result.append("⚠️  Not a Git repository\n");

            if (repositoryUrl != null && !repositoryUrl.isBlank()) {
                result.append("ℹ️  Repository URL configured: ")
                        .append(repositoryUrl)
                        .append("\n");
                result.append("ℹ️  Will clone on first sync\n");
            } else {
                result.append("⚠️  No repository URL configured\n");
            }
        }

        // Check credentials
        if (username != null && !username.isBlank()) {
            result.append("✅ Username configured\n");
        } else {
            result.append("⚠️  No username configured\n");
        }

        if (password != null && !password.isBlank()) {
            result.append("✅ Password/token configured\n");
        } else {
            result.append("⚠️  No password/token configured\n");
        }

        return result.toString();
    }

    /**
     * Open existing Git repository.
     */
    private Git openRepository(Path localPath) throws IOException {
        try {
            FileRepositoryBuilder builder = new FileRepositoryBuilder();
            Repository repository = builder.setGitDir(localPath.resolve(".git").toFile())
                    .readEnvironment()
                    .findGitDir()
                    .build();

            return new Git(repository);
        } catch (IOException e) {
            throw new IOException("Failed to open Git repository: " + localPath, e);
        }
    }
}
