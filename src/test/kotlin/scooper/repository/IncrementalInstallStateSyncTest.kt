package scooper.repository

import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import scooper.data.App
import scooper.data.AppStatus
import scooper.service.GitHistoryService
import scooper.service.ScoopTempRoot
import scooper.repository.db.AppEntity
import scooper.repository.db.Apps
import scooper.repository.db.BucketEntity
import scooper.repository.db.Buckets
import scooper.service.createInMemoryAppsRepository
import scooper.util.execute
import java.io.File
import java.time.LocalDateTime

/** Incremental refresh must promote DB rows to installed when the app is present on disk. */
class IncrementalInstallStateSyncTest {

    @TempDir
    lateinit var tempDir: File

    private val root by lazy { ScoopTempRoot(tempDir) }
    private val gitHistory = GitHistoryService()

    @AfterEach
    fun removeJunctions() = root.removeJunctions()

    private fun initBucket(name: String) {
        val dir = bucketDir(name)
        assertEquals(0, execute("git", "init", asShell = false, workingDir = dir).resultCode)
        execute("git", "config", "user.name", "TestUser", asShell = false, workingDir = dir)
        execute("git", "config", "user.email", "test@example.com", asShell = false, workingDir = dir)
        assertEquals(0, execute("git", "add", "-A", asShell = false, workingDir = dir).resultCode)
        val commit = execute("git", "commit", "-m", "init bucket", asShell = false, workingDir = dir)
        assertEquals(0, commit.resultCode, commit.output.joinToString("\n"))
    }

    private fun bucketDir(name: String): File = File(tempDir, "buckets/$name")

    private fun seedUninstalled(
        repository: AppsRepository,
        name: String,
        bucket: String,
        version: String,
    ) {
        transaction {
            val bkt = BucketEntity.find { Buckets.name eq bucket }.single()
            AppEntity.new {
                this.name = name
                latestVersion = version
                this.version = "0.1"
                status = AppStatus.UNINSTALL
                this.bucket = bkt
                createAt = LocalDateTime.now()
                updateAt = LocalDateTime.now()
            }
        }
    }

    private fun seedInstalled(
        repository: AppsRepository,
        name: String,
        bucket: String,
        version: String,
        latestVersion: String = version,
        global: Boolean = false,
    ) {
        transaction {
            val bkt = BucketEntity.find { Buckets.name eq bucket }.single()
            AppEntity.new {
                this.name = name
                this.latestVersion = latestVersion
                this.version = version
                status = AppStatus.INSTALLED
                this.bucket = bkt
                this.global = global
                createAt = LocalDateTime.now()
                updateAt = LocalDateTime.now()
            }
        }
    }

    private fun seedIndexedHead(repository: AppsRepository, bucket: String) {
        val head = gitHistory.getHeadCommit(bucketDir(bucket))
        assertTrue(head != null, "bucket $bucket must have a HEAD commit")
        repository.updateManifestTimes(bucket, emptyMap(), head!!)
    }

    private fun row(repository: AppsRepository, name: String, bucket: String): App =
        repository.getApps(query = name).value.first {
            it.name == name && it.bucket?.name == bucket
        }

    @Test
    fun `incremental refresh promotes a disk installed app from uninstall to installed`() {
        root.writeManifest("main", "ripgrep", "14.1.0")
        initBucket("main")
        root.markInstalled("ripgrep", version = "14.0", recordBucket = "main")
        val repository = createInMemoryAppsRepository(root.client())

        repository.loadBuckets()
        seedUninstalled(repository, "ripgrep", "main", "14.1.0")
        seedIndexedHead(repository, "main")

        repository.loadApps(incremental = true)

        val app = row(repository, "ripgrep", "main")
        assertEquals(AppStatus.INSTALLED, app.status)
        assertEquals("14.0", app.version)
        assertEquals("14.1.0", app.latestVersion)
        assertEquals("main", app.bucket?.name)
    }

    @Test
    fun `cross bucket duplicate promotes only the bucket named in the install record`() {
        root.writeManifest("main", "ripgrep", "14.1.0")
        root.writeManifest("extras", "ripgrep", "14.2.0")
        initBucket("main")
        initBucket("extras")
        root.markInstalled("ripgrep", version = "14.0", recordBucket = "main")
        val repository = createInMemoryAppsRepository(root.client())

        repository.loadBuckets()
        seedUninstalled(repository, "ripgrep", "main", "14.1.0")
        seedUninstalled(repository, "ripgrep", "extras", "14.2.0")
        seedIndexedHead(repository, "main")
        seedIndexedHead(repository, "extras")

        repository.loadApps(incremental = true)

        assertEquals(AppStatus.INSTALLED, row(repository, "ripgrep", "main").status)
        assertEquals("14.0", row(repository, "ripgrep", "main").version)
        assertEquals(AppStatus.UNINSTALL, row(repository, "ripgrep", "extras").status)
    }

    @Test
    fun `promotes the uninstall row only when no installed row of the same name lives in another bucket`() {
        root.writeManifest("main", "ripgrep", "14.1.0")
        root.writeManifest("extras", "ripgrep", "14.2.0")
        initBucket("main")
        initBucket("extras")
        root.markInstalled("ripgrep", version = "14.0", recordBucket = "main")
        val repository = createInMemoryAppsRepository(root.client())

        repository.ensureBucket("main")
        repository.ensureBucket("extras")
        repository.loadBuckets()
        seedUninstalled(repository, "ripgrep", "main", "14.1.0")
        seedInstalled(repository, "ripgrep", "extras", "14.2.0")
        seedIndexedHead(repository, "main")
        seedIndexedHead(repository, "extras")

        repository.loadApps(incremental = true)

        assertEquals(AppStatus.UNINSTALL, row(repository, "ripgrep", "extras").status)
        assertEquals(AppStatus.INSTALLED, row(repository, "ripgrep", "main").status)
        assertEquals("14.0", row(repository, "ripgrep", "main").version)
    }

    @Test
    fun `incremental refresh copies the global flag from the installed snapshot`() {
        root.writeManifest("main", "ripgrep", "14.1.0")
        initBucket("main")
        root.markInstalled("ripgrep", version = "14.0", recordBucket = "main", global = true)
        val repository = createInMemoryAppsRepository(root.client(globalRoot = true))

        repository.loadBuckets()
        seedUninstalled(repository, "ripgrep", "main", "14.1.0")
        seedIndexedHead(repository, "main")

        repository.loadApps(incremental = true)

        val app = row(repository, "ripgrep", "main")
        assertEquals(AppStatus.INSTALLED, app.status)
        assertTrue(app.global)
    }

    @Test
    fun `two installed rows converge on the recorded origin in either insertion order`() {
        root.writeManifest("main", "ripgrep", "14.1.0")
        root.writeManifest("extras", "ripgrep", "14.2.0")
        initBucket("main")
        initBucket("extras")
        root.markInstalled("ripgrep", version = "14.0", recordBucket = "main")
        val repository = createInMemoryAppsRepository(root.client())

        repository.loadBuckets()
        seedIndexedHead(repository, "main")
        seedIndexedHead(repository, "extras")

        for (mainFirst in listOf(true, false)) {
            if (mainFirst) {
                seedInstalled(repository, "ripgrep", "main", "14.1.0")
                seedInstalled(repository, "ripgrep", "extras", "14.2.0")
            } else {
                seedInstalled(repository, "ripgrep", "extras", "14.2.0")
                seedInstalled(repository, "ripgrep", "main", "14.1.0")
            }

            repository.loadApps(incremental = true)

            assertEquals(AppStatus.INSTALLED, row(repository, "ripgrep", "main").status)
            assertEquals("14.0", row(repository, "ripgrep", "main").version)
            assertEquals(AppStatus.UNINSTALL, row(repository, "ripgrep", "extras").status)
            assertEquals("14.2.0", row(repository, "ripgrep", "extras").version)
            assertFalse(row(repository, "ripgrep", "extras").global)

            transaction {
                AppEntity.find { Apps.name eq "ripgrep" }.forEach { it.delete() }
            }
        }
    }

    @Test
    fun `origin row is promoted and foreign installed row demoted without duplicate manifests`() {
        root.writeManifest("main", "ripgrep", "14.1.0")
        root.writeManifest("extras", "otherapp", "1.0")
        initBucket("main")
        initBucket("extras")
        root.markInstalled("ripgrep", version = "14.0", recordBucket = "main")
        val client = root.client()
        val repository = createInMemoryAppsRepository(client)

        repository.loadBuckets()
        seedUninstalled(repository, "ripgrep", "main", "14.1.0")
        seedInstalled(repository, "ripgrep", "extras", "14.2.0")
        seedIndexedHead(repository, "main")
        seedIndexedHead(repository, "extras")

        assertFalse(client.duplicateManifestNames().contains("ripgrep"))

        repository.loadApps(incremental = true)

        assertEquals(AppStatus.INSTALLED, row(repository, "ripgrep", "main").status)
        assertEquals("14.0", row(repository, "ripgrep", "main").version)
        assertEquals(AppStatus.UNINSTALL, row(repository, "ripgrep", "extras").status)
        assertEquals("14.2.0", row(repository, "ripgrep", "extras").version)
    }

    @Test
    fun `case variant bucket row stays uninstalled when origin is installed`() {
        root.writeManifest("main", "ripgrep", "14.1.0")
        initBucket("main")
        root.markInstalled("ripgrep", version = "14.0", recordBucket = "main")
        val repository = createInMemoryAppsRepository(root.client())

        repository.loadBuckets()
        transaction {
            BucketEntity.new {
                name = "MAIN"
                url = null
            }
        }
        seedUninstalled(repository, "ripgrep", "main", "14.1.0")
        seedUninstalled(repository, "ripgrep", "MAIN", "14.1.0")
        seedIndexedHead(repository, "main")
        val head = gitHistory.getHeadCommit(bucketDir("main"))!!
        repository.updateManifestTimes("MAIN", emptyMap(), head)

        repository.loadApps(incremental = true)

        assertEquals(AppStatus.INSTALLED, row(repository, "ripgrep", "main").status)
        assertEquals("14.0", row(repository, "ripgrep", "main").version)
        assertEquals(AppStatus.UNINSTALL, row(repository, "ripgrep", "MAIN").status)
    }

    @Test
    fun `case variant installed rows converge on the exact recorded origin in either insertion order`() {
        root.writeManifest("main", "ripgrep", "14.1.0")
        initBucket("main")
        root.markInstalled("ripgrep", version = "14.0", recordBucket = "main")
        val repository = createInMemoryAppsRepository(root.client())

        repository.loadBuckets()
        transaction {
            BucketEntity.new {
                name = "MAIN"
                url = null
            }
        }
        seedIndexedHead(repository, "main")
        val head = gitHistory.getHeadCommit(bucketDir("main"))!!
        repository.updateManifestTimes("MAIN", emptyMap(), head)

        for (mainFirst in listOf(true, false)) {
            if (mainFirst) {
                seedInstalled(repository, "ripgrep", "main", "14.0")
                seedInstalled(
                    repository, "ripgrep", "MAIN", "13.0",
                    latestVersion = "14.1.0", global = true,
                )
            } else {
                seedInstalled(
                    repository, "ripgrep", "MAIN", "13.0",
                    latestVersion = "14.1.0", global = true,
                )
                seedInstalled(repository, "ripgrep", "main", "14.0")
            }

            repository.loadApps(incremental = true)

            assertEquals(AppStatus.INSTALLED, row(repository, "ripgrep", "main").status)
            assertEquals("14.0", row(repository, "ripgrep", "main").version)
            assertEquals(AppStatus.UNINSTALL, row(repository, "ripgrep", "MAIN").status)
            assertEquals("14.1.0", row(repository, "ripgrep", "MAIN").version)
            assertFalse(row(repository, "ripgrep", "MAIN").global)

            transaction {
                AppEntity.find { Apps.name eq "ripgrep" }.forEach { it.delete() }
            }
        }
    }

    @Test
    fun `rewrites the bucket id when the record bucket differs only in case and no app row matches`() {
        root.writeManifest("main", "ripgrep", "14.1.0")
        root.writeManifest("extras", "otherapp", "1.0")
        initBucket("main")
        initBucket("extras")
        root.markInstalled("ripgrep", version = "14.0", recordBucket = "MAIN")
        val repository = createInMemoryAppsRepository(root.client())

        repository.loadBuckets()
        seedUninstalled(repository, "ripgrep", "extras", "14.1.0")
        seedIndexedHead(repository, "main")
        seedIndexedHead(repository, "extras")

        repository.loadApps(incremental = true)

        val app = row(repository, "ripgrep", "main")
        assertEquals(AppStatus.INSTALLED, app.status)
        assertEquals("14.0", app.version)
        assertEquals("14.1.0", app.latestVersion)
        assertEquals("main", app.bucket?.name)
        assertFalse(app.global)
    }

    @Test
    fun `missing or non bucket install record leaves the row uninstalled`() {
        root.writeManifest("main", "fd", "1.0")
        root.writeManifest("extras", "fd", "1.1")
        initBucket("main")
        initBucket("extras")
        root.markInstalled("fd", version = "1.0", recordBucket = null, recordJson = null)
        val repository = createInMemoryAppsRepository(root.client())

        repository.loadBuckets()
        seedUninstalled(repository, "fd", "main", "1.0")
        seedUninstalled(repository, "fd", "extras", "1.1")
        seedIndexedHead(repository, "main")
        seedIndexedHead(repository, "extras")

        repository.loadApps(incremental = true)

        assertEquals(AppStatus.UNINSTALL, row(repository, "fd", "main").status)
        assertEquals(AppStatus.UNINSTALL, row(repository, "fd", "extras").status)
    }

    @Test
    fun `direct file install record leaves the row uninstalled`() {
        root.writeManifest("main", "fd", "1.0")
        root.writeManifest("extras", "fd", "1.1")
        initBucket("main")
        initBucket("extras")
        root.markInstalled(
            "fd",
            version = "1.0",
            recordBucket = null,
            recordJson = """{"url":"file:///C:/tmp/fd.json"}""",
        )
        val repository = createInMemoryAppsRepository(root.client())

        repository.loadBuckets()
        seedUninstalled(repository, "fd", "main", "1.0")
        seedUninstalled(repository, "fd", "extras", "1.1")
        seedIndexedHead(repository, "main")
        seedIndexedHead(repository, "extras")

        repository.loadApps(incremental = true)

        assertEquals(AppStatus.UNINSTALL, row(repository, "fd", "main").status)
        assertEquals(AppStatus.UNINSTALL, row(repository, "fd", "extras").status)
    }
}
