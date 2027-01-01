/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches-library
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

package app.morphe.util

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FindFieldFromToStringTest {

    private val append = "Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;"

    private fun toStringMethod(smali: String): MutableMethod = ImmutableMethod(
        "LTest;",
        "toString",
        listOf(),
        "Ljava/lang/String;",
        AccessFlags.PUBLIC.value,
        null,
        null,
        MutableMethodImplementation(6),
    ).toMutable().apply {
        addInstructions(0, smali)
    }

    @Test
    fun `field converted to a string before the name`() {
        val method = toStringMethod(
            """
                iget-object v0, p0, LTest;->first:Ljava/lang/Object;
                invoke-static { v0 }, Ljava/lang/String;->valueOf(Ljava/lang/Object;)Ljava/lang/String;
                move-result-object v3
                iget-object v0, p0, LTest;->second:Ljava/lang/String;
                new-instance v1, Ljava/lang/StringBuilder;
                const-string v2, "Test{first="
                invoke-direct { v1, v2 }, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
                invoke-virtual { v1, v3 }, $append
                const-string v2, ", second="
                invoke-virtual { v1, v2 }, $append
                invoke-virtual { v1, v0 }, $append
                invoke-virtual { v1 }, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
                move-result-object v0
                return-object v0
            """
        )

        assertEquals("first", method.findFieldFromToString("first=").name)
        assertEquals("second", method.findFieldFromToString("second=").name)
    }

    @Test
    fun `value appended to the next StringBuilder`() {
        val method = toStringMethod(
            """
                new-instance v1, Ljava/lang/StringBuilder;
                const-string v2, "first="
                invoke-direct { v1, v2 }, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
                invoke-virtual { v1 }, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
                move-result-object v0
                new-instance v3, Ljava/lang/StringBuilder;
                invoke-direct { v3, v0 }, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
                iget-object v0, p0, LTest;->first:Ljava/lang/String;
                invoke-virtual { v3, v0 }, $append
                return-object v0
            """
        )

        assertEquals("first", method.findFieldFromToString("first=").name)
    }

    @Test
    fun `different fields in two branches throw`() {
        val method = toStringMethod(
            """
                iget-object v0, p0, LTest;->first:Ljava/lang/String;
                if-eqz v0, :second
                const-string v2, "first="
                goto :append
                :second
                iget-object v0, p0, LTest;->second:Ljava/lang/String;
                const-string v2, "second="
                :append
                new-instance v1, Ljava/lang/StringBuilder;
                invoke-direct { v1, v2 }, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
                invoke-virtual { v1, v0 }, $append
                return-object v0
            """
        )

        assertFailsWith<PatchException> { method.findFieldFromToString("second=") }
    }

    @Test
    fun `name passed to another method throws instead of finding the next field`() {
        val method = toStringMethod(
            """
                new-instance v1, Ljava/lang/StringBuilder;
                invoke-direct { v1 }, Ljava/lang/StringBuilder;-><init>()V
                const-string v2, "first="
                iget-object v0, p0, LTest;->first:Ljava/lang/String;
                invoke-static { v1, v2, v0 }, LOutlined;->append(Ljava/lang/StringBuilder;Ljava/lang/String;Ljava/lang/String;)V
                const-string v2, "second="
                invoke-virtual { v1, v2 }, $append
                iget-object v0, p0, LTest;->second:Ljava/lang/String;
                invoke-virtual { v1, v0 }, $append
                return-object v0
            """
        )

        assertFailsWith<PatchException> { method.findFieldFromToString("first=") }
        assertEquals("second", method.findFieldFromToString("second=").name)
    }

    @Test
    fun `value of a method call is not a field`() {
        val method = toStringMethod(
            """
                new-instance v1, Ljava/lang/StringBuilder;
                const-string v2, "first="
                invoke-direct { v1, v2 }, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
                invoke-virtual { p0 }, LTest;->getFirst()Ljava/lang/String;
                move-result-object v0
                invoke-virtual { v1, v0 }, $append
                return-object v0
            """
        )

        assertFailsWith<PatchException> { method.findFieldFromToString("first=") }
    }
}
