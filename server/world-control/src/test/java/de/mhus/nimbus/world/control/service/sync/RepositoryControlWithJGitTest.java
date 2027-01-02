package de.mhus.nimbus.world.control.service.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.transport.URIish;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RepositoryControlWithJGitTest {

    private final RepositoryControlWithJGit control = new RepositoryControlWithJGit();

    @TempDir
    Path temp;

    private Path remote;
    private Path local;

    @BeforeEach
    void setUp() throws Exception {
        remote = temp.resolve("remote.git");
        local = temp.resolve("local");
        Git.init()
                .setBare(true)
                .setInitialBranch("main")
                .setDirectory(remote.toFile())
                .call()
                .close();

        // First commit, so that the other clones have a branch to start from
        Path seed = temp.resolve("seed");
        try (Git git =
                Git.init().setInitialBranch("main").setDirectory(seed.toFile()).call()) {
            git.remoteAdd()
                    .setName("origin")
                    .setUri(new URIish(remote.toUri().toURL()))
                    .call();
        }
        Files.writeString(seed.resolve("seed.txt"), "seed");
        control.commitAndPush(seed, "seed", null, null);

        control.initOrClone(local, remote.toUri().toString(), "main", null, null);
    }

    @Test
    void pushesNewChanges() throws Exception {
        Files.writeString(local.resolve("a.txt"), "a");

        control.commitAndPush(local, "export", null, null);

        assertThat(head(remote)).isEqualTo(head(local));
    }

    @Test
    void succeedsWithoutChanges() throws Exception {
        ObjectId before = head(remote);

        control.commitAndPush(local, "export", null, null);

        assertThat(head(remote)).isEqualTo(before);
    }

    @Test
    void rejectedPushIsAnError() throws Exception {
        Path other = temp.resolve("other");
        control.initOrClone(other, remote.toUri().toString(), "main", null, null);
        Files.writeString(other.resolve("b.txt"), "b");
        control.commitAndPush(other, "other", null, null);
        Files.writeString(local.resolve("a.txt"), "a");

        assertThatThrownBy(() -> control.commitAndPush(local, "export", null, null))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("REJECTED");
    }

    @Test
    void commitOfAFailedPushIsPushedNextTime() throws Exception {
        Path moved = temp.resolve("moved.git");
        Files.move(remote, moved);
        Files.writeString(local.resolve("a.txt"), "a");
        assertThatThrownBy(() -> control.commitAndPush(local, "export", null, null))
                .isInstanceOf(IOException.class);
        Files.move(moved, remote);

        control.commitAndPush(local, "export", null, null);

        assertThat(head(remote)).isEqualTo(head(local));
    }

    @Test
    void repositoryWithoutRemoteOnlyCommits() throws Exception {
        Path alone = temp.resolve("alone");
        Files.createDirectories(alone);
        control.initOrClone(alone, null, null, null, null);
        Files.writeString(alone.resolve("a.txt"), "a");

        control.commitAndPush(alone, "export", null, null);

        assertThat(head(alone)).isNotNull();
    }

    @Test
    void repositoryWithoutRemoteHasNothingToPull() throws Exception {
        Path alone = temp.resolve("alone");
        Files.createDirectories(alone);
        control.initOrClone(alone, null, null, null, null);
        Files.writeString(alone.resolve("a.txt"), "a");
        control.commitAndPush(alone, "export", null, null);

        assertThatCode(() -> control.pull(alone, null, null)).doesNotThrowAnyException();
    }

    @Test
    void conflictIsAnErrorAndLeavesTheBranchCheckedOut() throws Exception {
        Path other = temp.resolve("other");
        control.initOrClone(other, remote.toUri().toString(), "main", null, null);
        Files.writeString(other.resolve("seed.txt"), "other");
        control.commitAndPush(other, "other", null, null);
        Files.writeString(local.resolve("seed.txt"), "local");
        assertThatThrownBy(() -> control.commitAndPush(local, "export", null, null))
                .isInstanceOf(IOException.class);
        ObjectId before = head(local);

        assertThatThrownBy(() -> control.pull(local, null, null)).isInstanceOf(IOException.class);

        try (Git git = Git.open(local.toFile())) {
            assertThat(git.getRepository().getFullBranch()).isEqualTo("refs/heads/main");
        }
        assertThat(head(local)).isEqualTo(before);
        assertThat(local.resolve("seed.txt")).hasContent("local");
    }

    private static ObjectId head(Path repository) throws IOException {
        try (Git git = Git.open(repository.toFile())) {
            return git.getRepository().resolve("HEAD");
        }
    }
}
