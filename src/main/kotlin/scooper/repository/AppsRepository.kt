package scooper.repository

import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.neq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.notInList
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDateTime
import scooper.data.App
import scooper.data.AppStatus
import scooper.data.Bucket
import scooper.data.InstallOrigin
import scooper.repository.db.AppEntity
import scooper.repository.db.Apps
import scooper.repository.db.BucketEntity
import scooper.repository.db.Buckets
import scooper.service.GitHistoryService
import scooper.service.GitHistoryService.ManifestTimes
import scooper.service.InstalledAppInfo
import scooper.service.ScoopClient
import scooper.util.PAGE_SIZE
import scooper.util.logger

data class PaginatedResult<T>(
    val value: List<T>,
    val totalCount: Long
)

data class BucketIndexState(
    val name: String,
    val lastIndexedCommit: String?,
)

class AppsRepository(
    private val scoopClient: ScoopClient,
    private val gitHistoryService: GitHistoryService,
) {
    private val logger by logger()
    private val writeLock = Any()

    fun getBuckets(): List<Bucket> = transaction {
        BucketEntity.all().map { Bucket(name = it.name, url = it.url) }
    }

    fun getApps(
        query: String = "",
        bucket: String = "",
        scope: String = "all",
        offset: Long = 0L,
        limit: Int = PAGE_SIZE,
        sort: String = "updated",
        sortOrder: String = "desc"
    ): PaginatedResult<App> = transaction {
        // Deduplicate: only include one row per (name, bucket_id)
        val dedupIds = Apps.select(Apps.id.max()).groupBy(Apps.name, Apps.bucketId)

        val conditions = Apps.leftJoin(Buckets).selectAll()
        conditions.andWhere { Apps.id inSubQuery dedupIds }

        // FTS + LIKE combined search: FTS results ranked first, LIKE fills gaps
        val ftsIds = if (query.isNotBlank()) searchFts(query) else null
        if (query.isNotBlank()) {
            val likeOps = buildLikeOps(query)
            when {
                likeOps.isNotEmpty() && ftsIds != null && ftsIds.isNotEmpty() -> {
                    val likeCondition = likeOps.reduce { acc, op -> acc or op }
                    conditions.andWhere { (Apps.id inList ftsIds) or likeCondition }
                }
                likeOps.isNotEmpty() -> {
                    val likeCondition = likeOps.reduce { acc, op -> acc or op }
                    conditions.andWhere { likeCondition }
                }
                ftsIds != null && ftsIds.isNotEmpty() -> {
                    conditions.andWhere { Apps.id inList ftsIds }
                }
                else -> {
                    conditions.andWhere { Apps.id eq -1 }
                }
            }
        }
        if (bucket.isNotBlank()) {
            conditions.andWhere { Buckets.name eq bucket }
        }

        val installedStr = AppStatus.INSTALLED.name.lowercase()
        if (scope == installedStr) {
            conditions.andWhere { Apps.status eq installedStr }
        } else if (scope == "updates") {
            conditions.andWhere { Apps.status eq installedStr and (Apps.version neq Apps.latestVersion) }
        }

        val wrapRows = AppEntity.wrapRows(conditions)
        val totalCount = wrapRows.count()

        val column = when (sort) {
            "name" -> Apps.name
            "added" -> Apps.createAt
            else -> Apps.updateAt
        }
        val order = column to if (sortOrder == "asc") SortOrder.ASC else SortOrder.DESC

        val result = when {
            sort == "bestmatch" && query.isNotBlank() && ftsIds != null && ftsIds.isNotEmpty() -> {
                val rankCase = if (ftsIds.size == 1) {
                    Case().When(Apps.id eq ftsIds[0], intLiteral(0)).Else(intLiteral(1))
                } else {
                    var base = Case().When(Apps.id eq ftsIds[0], intLiteral(0))
                    for (i in 1 until ftsIds.size) {
                        base = base.When(Apps.id eq ftsIds[i], intLiteral(i))
                    }
                    base.Else(intLiteral(ftsIds.size))
                }
                wrapRows.orderBy(rankCase to SortOrder.ASC, Apps.name to SortOrder.ASC)
            }
            ftsIds != null && ftsIds.isNotEmpty() -> {
                val ftsPriority = Case()
                    .When(Apps.id inList ftsIds, intLiteral(0))
                    .Else(intLiteral(1))
                wrapRows.orderBy(ftsPriority to SortOrder.ASC, order)
            }
            else -> {
                wrapRows.orderBy(order)
            }
        }.limit(limit).offset(offset)

        val apps = result.map { row ->
            App(
                name = row.name,
                latestVersion = row.latestVersion,
                version = row.version,
                global = row.global,
                description = row.description,
                status = row.status,
                homepage = row.homepage,
                url = row.url,
                createAt = row.createAt,
                updateAt = row.updateAt,
                bucket = row.bucket?.let { Bucket(name = it.name) },
                shortcuts = row.shortcuts,
            )
        }
        PaginatedResult<App>(
            value = apps,
            totalCount = totalCount,
        )
    }

    fun getUpdateCount(): Long = transaction {
        Apps.selectAll()
            .where { Apps.status eq AppStatus.INSTALLED.name.lowercase() and (Apps.version neq Apps.latestVersion) }
            .count()
    }

    fun loadAll() {
        loadBuckets()
        loadApps(incremental = false)
        rebuildFtsIndex()
    }

    fun loadApps(incremental: Boolean = true) {
        val installed = scoopClient.installedSnapshot()

        // Phase 1: Compute changes (outside transaction)
        val changes = computeBucketChanges(incremental, installed)
        val fullLoadApps = computeFullLoadApps(incremental, changes.bucketsNeedingFullLoad, installed)

        // Phase 2: Apply changes (inside transaction)
        applyDbChanges(changes, fullLoadApps, installed)
    }

    /** Compute bucket changes: Git diff incremental or full reload marker */
    private data class BucketChanges(
        val changedApps: List<App>,
        val deletedNames: List<Pair<String, String>>,
        val bucketsNeedingFullLoad: Set<String>,
    )

    private fun computeBucketChanges(
        incremental: Boolean,
        installed: Map<String, InstalledAppInfo>,
    ): BucketChanges {
        val bucketStates = getBucketIndexStates()
        val bucketDirsByName = scoopClient.bucketDirs.associateBy { it.name }

        val allChangedApps = mutableListOf<App>()
        val deletedAppNames = mutableListOf<Pair<String, String>>()
        val bucketsNeedingFullLoad = mutableSetOf<String>()

        for (state in bucketStates) {
            if (!incremental) {
                bucketsNeedingFullLoad.add(state.name)
                continue
            }

            val bucketDir = bucketDirsByName[state.name] ?: continue
            val lastCommit = GitHistoryService.commitFromIndexState(state.lastIndexedCommit)
            if (lastCommit == null) {
                bucketsNeedingFullLoad.add(state.name)
                continue
            }

            val headCommit = gitHistoryService.getHeadCommit(bucketDir)
            if (headCommit == lastCommit) continue

            val changes = gitHistoryService.getManifestChanges(bucketDir, lastCommit)
            if (changes == null) {
                bucketsNeedingFullLoad.add(state.name)
                continue
            }
            if (changes.addedOrModified.isEmpty() && changes.deleted.isEmpty()) continue

            val bucket = Bucket(name = state.name, url = "")
            allChangedApps.addAll(
                scoopClient.buildAppsFromManifestNames(bucketDir, changes.addedOrModified, bucket, installed)
            )
            for (fileName in changes.deleted) {
                deletedAppNames.add(fileName.removeSuffix(".json") to state.name)
            }
        }

        return BucketChanges(allChangedApps, deletedAppNames, bucketsNeedingFullLoad)
    }

    private fun computeFullLoadApps(
        incremental: Boolean,
        bucketsNeedingFullLoad: Set<String>,
        installed: Map<String, InstalledAppInfo>,
    ): List<App> {
        if (bucketsNeedingFullLoad.isEmpty()) return emptyList()
        val all = scoopClient.buildAllApps(installed)
        return if (incremental) all.filter { it.bucket?.name in bucketsNeedingFullLoad } else all
    }

    private fun applyDbChanges(
        changes: BucketChanges,
        fullLoadApps: List<App>,
        installed: Map<String, InstalledAppInfo>,
    ) = synchronized(writeLock) {
        transaction {
            // Apply incremental changes
            upsertApps(changes.changedApps, preserveUpdateAt = false)

            // Cleanup deleted manifests
            if (changes.deletedNames.isNotEmpty()) {
                val deletedByBucket = changes.deletedNames.groupBy { it.second }
                for ((bucketName, namePairs) in deletedByBucket) {
                    val bkt = BucketEntity.find { Buckets.name eq bucketName }.firstOrNull() ?: continue
                    val names = namePairs.map { it.first }
                    AppEntity.find { Apps.name inList names and (Apps.bucketId eq bkt.id) }
                        .forEach { it.delete() }
                }
            }

            // Full reload overlay
            if (fullLoadApps.isNotEmpty()) {
                upsertApps(fullLoadApps, preserveUpdateAt = true)
                cleanupOutdatedApps(fullLoadApps, changes.bucketsNeedingFullLoad)
            }

            // Sync install status
            syncInstallState(installed)

            // Cleanup non-installed orphans
            Apps.deleteWhere {
                (Apps.bucketId eq null) and (Apps.status neq AppStatus.INSTALLED.name.lowercase())
            }
        }
    }

    private fun Transaction.cleanupOutdatedApps(
        fullLoadApps: List<App>,
        bucketsNeedingFullLoad: Set<String>,
    ) {
        val fullLoadAppNames = fullLoadApps.map { it.name }.toSet()
        val fullLoadBucketIds = BucketEntity.find {
            Buckets.name inList bucketsNeedingFullLoad.toList()
        }.map { it.id }.toSet()
        Apps.deleteWhere {
            (name notInList fullLoadAppNames) and
                    (bucketId inList fullLoadBucketIds) and
                    (status neq AppStatus.INSTALLED.name.lowercase())
        }
    }

    private fun Transaction.syncInstallState(
        installed: Map<String, InstalledAppInfo>,
    ) {
        if (installed.isEmpty()) return
        // Use original-case names from InstalledAppInfo (not lowercase map keys)
        // to match DB Apps.name which preserves original case from manifest filenames.
        val installedNames = installed.values.map { it.name }
        val staleInstalled = AppEntity.find {
            (Apps.status eq AppStatus.INSTALLED.name.lowercase()) and
                    (Apps.name notInList installedNames)
        }
        for (entity in staleInstalled) {
            val bucketExists = entity.bucket?.name?.let { it in scoopClient.bucketNames } ?: false
            if (bucketExists) {
                entity.status = AppStatus.UNINSTALL
                entity.version = entity.latestVersion
                entity.global = false
            } else {
                entity.delete()
            }
        }

        // Reconcile every installed app in one pass: the install record's origin
        // bucket decides which row owns the installation, never DB row order.
        for (info in installed.values) {
            val rows = AppEntity.find { Apps.name eq info.name }.toList().sortedBy { it.id.value }
            if (rows.isEmpty()) continue
            val loneInstalledRow = rows.singleOrNull { it.status == AppStatus.INSTALLED }
            if (rows.all { it.status == AppStatus.INSTALLED } && loneInstalledRow?.bucket != null) continue

            val origin = recordOriginBucket(info) ?: continue
            val canonicalOrigin = resolveBucketName(origin) ?: continue

            // Prefer the exact-case row; a case-variant bucket name is a legacy row.
            val originRow = rows.firstOrNull { it.bucket?.name == canonicalOrigin }
                ?: rows.firstOrNull { sameBucketName(it.bucket?.name, canonicalOrigin) }
            val target = originRow ?: loneInstalledRow ?: rows.first()
            if (originRow == null) {
                target.bucket = BucketEntity.find { Buckets.name eq canonicalOrigin }.firstOrNull() ?: continue
            }
            if (target.status != AppStatus.INSTALLED ||
                target.version != info.version ||
                target.global != info.isGlobal
            ) {
                target.status = AppStatus.INSTALLED
                target.version = info.version
                target.global = info.isGlobal
            }
            for (row in rows) {
                if (row.id == target.id || row.status != AppStatus.INSTALLED) continue
                row.status = AppStatus.UNINSTALL
                row.version = row.latestVersion
                row.global = false
            }
        }
    }

    private fun sameBucketName(left: String?, right: String?): Boolean =
        left != null && right != null && left.equals(right, ignoreCase = true)

    /** Match a recorded bucket name against the actual bucket directories, preferring exact case. */
    private fun resolveBucketName(name: String): String? {
        val names = scoopClient.bucketNames
        if (name in names) return name
        val candidates = names.filter { sameBucketName(it, name) }
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates.single()
        val selected = candidates.sorted().first()
        logger.warn("Ambiguous bucket name '$name' matches ${candidates.joinToString()}; using '$selected'")
        return selected
    }

    /** Origin bucket recorded by Scoop, or null when the record is absent or unreadable. */
    private fun recordOriginBucket(info: InstalledAppInfo): String? = try {
        val record = scoopClient.readInstallRecord(info.appDir.resolve("current").toPath())
        record.bucket?.takeIf { record.origin == InstallOrigin.Bucket && it.isNotBlank() }
    } catch (e: Exception) {
        logger.warn("Failed to read install record for ${info.name}: ${e.message}")
        null
    }

    /**
     * Insert or update apps without touching timestamps. A no-bucket write converges into a
     * same-name row (orphan first, then bucket row keeping its attribution) so Save to Bucket
     * followed by a direct install never yields two Discover entries. Public for the
     * direct-install path.
     */
    fun upsertApps(apps: List<App>) = synchronized(writeLock) { transaction {
        upsertApps(apps, preserveUpdateAt = false)
    } }

    private fun upsertApps(apps: List<App>, preserveUpdateAt: Boolean) {
        for (app in apps) {
            if (app.bucket != null) {
                // App with a bucket: find by name and bucket
                val query = Apps.leftJoin(Buckets).selectAll().where { Apps.name eq app.name }
                val rows = AppEntity.wrapRows(query).toList()
                val bkt = BucketEntity.find { Buckets.name eq app.bucket!!.name }.firstOrNull()
                if (rows.isEmpty()) {
                    AppEntity.new { update(app, bkt) }
                } else {
                    val existing = rows.maxBy { it.id.value }
                    rows.filter { it.id != existing.id }.forEach { it.delete() }
                    // A manifest change in another bucket must not steal the installed row
                    // of a cross-bucket duplicate name (it would report a bogus update).
                    val installedIn = installedOriginBucket(app.name)
                    if (existing.bucket != null &&
                        installedIn != null &&
                        installedIn != bkt?.name &&
                        existing.status == AppStatus.INSTALLED &&
                        app.status == AppStatus.UNINSTALL
                    ) {
                        continue
                    }
                    val updatedApp = if (preserveUpdateAt) {
                        app.copy(createAt = existing.createAt, updateAt = existing.updateAt)
                    } else {
                        app.copy(createAt = existing.createAt)
                    }
                    existing.update(updatedApp, bkt)
                }
            } else {
                // Orphan app (no bucket): find by name where bucket is null
                val query = Apps.selectAll().where { (Apps.name eq app.name) and (Apps.bucketId eq null) }
                val existing = AppEntity.wrapRows(query).firstOrNull()
                // No orphan row: reuse the same-name bucket row (attribution kept), otherwise
                // Save to Bucket followed by a direct install shows two Discover entries.
                val fallback = existing ?: AppEntity.wrapRows(
                    Apps.selectAll().where { Apps.name eq app.name }
                ).minByOrNull { it.id.value }
                if (fallback != null) {
                    val updatedApp = if (preserveUpdateAt) {
                        app.copy(createAt = fallback.createAt, updateAt = fallback.updateAt)
                    } else {
                        app.copy(createAt = fallback.createAt)
                    }
                    fallback.update(updatedApp, fallback.bucket)
                } else {
                    AppEntity.new { update(app, null) }
                }
            }
        }
    }

    fun loadBuckets() = synchronized(writeLock) { transaction {
        for (bucketDir in scoopClient.bucketDirs) {
            val bucket = bucketDir.name
            if (Buckets.selectAll().where { Buckets.name eq bucket }.count() <= 0) {
                BucketEntity.new {
                    name = bucket
                    url = scoopClient.getRepoUrl(bucketDir)
                }
            }
        }
        val removedBuckets = BucketEntity.find { Buckets.name notInList scoopClient.bucketNames }.toList()
        if (removedBuckets.isNotEmpty()) {
            val removedBucketIds = removedBuckets.map { it.id }.toSet()
            // Delete non-installed apps belonging to removed buckets
            Apps.deleteWhere {
                (Apps.bucketId inList removedBucketIds) and
                        (Apps.status neq AppStatus.INSTALLED.name.lowercase())
            }
            // Keep installed apps but their bucketId will become null via SET_NULL
            removedBuckets.forEach { it.delete() }
        }
    } }

    /** Ensure a single bucket row exists; no full sync, no cleanup. */
    fun ensureBucket(bucketName: String) = synchronized(writeLock) { transaction {
        if (Buckets.selectAll().where { Buckets.name eq bucketName }.count() <= 0) {
            val bucketDir = scoopClient.bucketsBaseDir.resolve(bucketName)
            BucketEntity.new {
                name = bucketName
                url = scoopClient.getRepoUrl(bucketDir)
            }
        }
    } }

    fun updateApp(app: App) = synchronized(writeLock) { transaction {
        val query = Apps.leftJoin(Buckets).selectAll().where { Apps.name eq app.name }
        if (app.bucket != null) {
            query.andWhere { Buckets.name eq app.bucket!!.name }
        }
        // Pick max-id row to handle stale duplicates
        val appEntities = AppEntity.wrapRows(query).toList()
        val appEntity = appEntities.maxByOrNull { it.id.value } ?: return@transaction
        // Delete stale duplicates if any
        for (entity in appEntities) {
            if (entity.id != appEntity.id) entity.delete()
        }
        appEntity.update(
            app.copy(
                createAt = appEntity.createAt,
                updateAt = appEntity.updateAt,
            ),
            appEntity.bucket
        )
    } }

    /** Delete a single app by name (optionally scoped to bucket). */
    fun deleteApp(appName: String, bucketName: String? = null) = synchronized(writeLock) { transaction {
        val bkt = bucketName?.let { BucketEntity.find { Buckets.name eq it }.firstOrNull() }
        val query = Apps.selectAll().where { Apps.name eq appName }
        if (bkt != null) query.andWhere { Apps.bucketId eq bkt.id }
        AppEntity.wrapRows(query).toList().forEach { it.delete() }
    } }

    /** Delete orphan (bucketId null) INSTALLED rows for [appName].
     *  Called when the app is saved to a bucket: the bucket row takes over. */
    fun deleteOrphanInstalled(appName: String) = synchronized(writeLock) { transaction {
        Apps.deleteWhere {
            (Apps.name eq appName) and (Apps.bucketId eq null) and
                    (Apps.status eq AppStatus.INSTALLED.name.lowercase())
        }
    } }

    /** Insert or update a single app. If the app already exists (by name), update it; otherwise create a new record. */
    fun upsertApp(app: App) = synchronized(writeLock) { transaction {
        val bkt = app.bucket?.name?.let {
            BucketEntity.find { Buckets.name eq it }.firstOrNull()
        }
        val query = Apps.selectAll().where { Apps.name eq app.name }
        if (bkt != null) {
            query.andWhere { Apps.bucketId eq bkt.id }
        }
        val existing = AppEntity.wrapRows(query).firstOrNull()
        if (existing != null) {
            existing.update(
                app.copy(createAt = existing.createAt, updateAt = existing.updateAt),
                bkt,
            )
        } else {
            AppEntity.new { update(app, bkt) }
        }
    } }

    /** Bucket the app is currently attributed as installed in (DB status), or null. */
    internal fun installedOriginBucket(appName: String): String? = transaction {
        AppEntity.find {
            (Apps.name eq appName) and (Apps.status eq AppStatus.INSTALLED.name.lowercase())
        }.firstOrNull()?.bucket?.name
    }

    private fun AppEntity.update(
        app: App,
        bkt: BucketEntity?,
    ) {
        name = app.name
        version = app.version
        latestVersion = app.latestVersion
        status = app.status
        global = app.global
        description = app.description
        homepage = app.homepage
        url = app.url
        createAt = app.createAt ?: LocalDateTime.now()
        updateAt = app.updateAt ?: LocalDateTime.now()
        bucket = bkt
        shortcuts = app.shortcuts
    }

    /** Batch update manifest times from Git indexer and record bucket HEAD. */
    fun updateManifestTimes(
        bucketName: String,
        manifestTimes: Map<String, ManifestTimes>,
        headCommit: String,
    ) = synchronized(writeLock) { transaction {
        val bkt = BucketEntity.find { Buckets.name eq bucketName }.firstOrNull() ?: return@transaction

        for ((fileName, times) in manifestTimes) {
            val appName = fileName.removeSuffix(".json")
            val appEntity = AppEntity.find {
                Apps.name eq appName and (Apps.bucketId eq bkt.id)
            }.firstOrNull() ?: continue

            if (times.createAt != null) {
                appEntity.createAt = times.createAt
            }
            if (times.updateAt != null) {
                appEntity.updateAt = times.updateAt
            }
        }

        bkt.lastIndexedCommit = headCommit
    } }

    // ==================== Full-Text Search ====================

    /** Rebuild the FTS index from scratch. Call after bulk data changes. */
    fun rebuildFtsIndex() = transaction {
        exec("INSERT INTO apps_fts(apps_fts) VALUES ('rebuild')")
    }

    /** Search using FTS5 full-text index. Returns rowids ordered by bm25 relevance (lower score = better match). Returns null if FTS is unavailable. */
    private fun Transaction.searchFts(query: String): List<Int>? {
        val ftsQuery = buildFtsQuery(query) ?: return emptyList()
        return try {
            exec(
                "SELECT rowid FROM apps_fts WHERE apps_fts MATCH ? ORDER BY bm25(apps_fts)",
                args = listOf(VarCharColumnType() to ftsQuery)
            ) { rs ->
                val ids = mutableListOf<Int>()
                while (rs.next()) ids.add(rs.getInt(1))
                ids
            }
        } catch (e: Exception) {
            logger.warn("FTS search failed, falling back to LIKE: ${e.message}")
            null
        }
    }

    /** Build FTS5 query from user input.
     *  Supports: `firefox chrome` (AND), `firefox OR chrome`, `firefox -esr` (exclude). */
    private fun buildFtsQuery(query: String): String? {
        val tokens = query.trim().split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null

        val parts = mutableListOf<String>()
        for (token in tokens) {
            when {
                token.equals("OR", ignoreCase = true) -> parts.add("OR")
                token.startsWith("-") && token.length > 1 -> {
                    val word = token.removePrefix("-")
                    if (word.any { it.isLetterOrDigit() }) {
                        parts.add("NOT")
                        parts.add("\"${word.replace("\"", "")}\"*")
                    }
                }
                token.any { it.isLetterOrDigit() } -> {
                    parts.add("\"${token.replace("\"", "")}\"*")
                }
            }
        }
        if (parts.isEmpty()) return null
        return parts.joinToString(" ")
    }

    /** Build LIKE match ops from search query, filtering out OR/- syntax tokens.
     *  Each word produces (name LIKE OR description LIKE), words are ANDed together. */
    private fun buildLikeOps(query: String): List<Op<Boolean>> {
        val words = query.trim().split(Regex("\\s+"))
            .filter { it.isNotBlank() && !it.equals("OR", ignoreCase = true) && !it.startsWith("-") }
        if (words.isEmpty()) return emptyList()
        return words.map { word ->
            val escaped = word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            Op.build { Apps.name like "%$escaped%" or (Apps.description like "%$escaped%") }
        }
    }

    /** Read all bucket index states for background indexing. */
    fun getBucketIndexStates(): List<BucketIndexState> = transaction {
        BucketEntity.all().map {
            BucketIndexState(name = it.name, lastIndexedCommit = it.lastIndexedCommit)
        }
    }
}
