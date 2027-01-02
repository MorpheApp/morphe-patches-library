/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches-library/pull/63
 *
 * File-Specific License Notice (GPLv3 Section 7 Terms)
 *
 * This file is part of the Morphe project and is licensed under
 * the GNU General Public License version 3 (GPLv3), with the Additional
 * Terms under Section 7 described in the LICENSE file.
 *
 * https://www.gnu.org/licenses/gpl-3.0.html
 *
 * Section 7b: Notice Preservation
 * -------------------------------
 * This entire comment block must be preserved in all copies,
 * distributions, and derivative works of this file, in both
 * original and modified source forms.
 *
 * Portions of this software are provided "AS IS" by the Morphe software project.
 * Any express or implied warranties, including the implied warranties of
 * merchantability and fitness for a particular purpose, are disclaimed.
 */

package app.morphe.patches.all.misc.gms

import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.patch.patch

/**
 * Makes every known MicroG / GMS variant visible to the package manager,
 * so the extension can detect conflicting installs and log the installed version.
 *
 * Shared by multiple patches so the manifest queries are only added once.
 */
val gmsCorePackageQueriesPatch = patch {
    execute {
        resourceXml("AndroidManifest.xml").use { manifest ->
            val queries = manifest.elements("queries").firstOrNull() ?: manifest.root.appendChild("queries")

            listOf(
                "app.morphe.android.gms",
                "app.revanced.android.gms", // MicroG 7 and older.
                "com.mgoogle.android.gms",
                "org.microg.gms"
            ).forEach { packageName ->
                queries.appendChild("package") {
                    setAttribute("android:name", packageName)
                }
            }
        }
    }
}
