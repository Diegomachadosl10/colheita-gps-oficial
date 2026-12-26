package com.colheitagps.app

import android.app.Application
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],manifest=Config.NONE,application=Application::class)
class EnrollmentScreenTest {
    private fun views(view:View):List<View> = listOf(view)+(if(view is ViewGroup) (0 until view.childCount).flatMap {views(view.getChildAt(it))} else emptyList())
    private fun screen():LoginActivity {
        val activity=Robolectric.buildActivity(LoginActivity::class.java).get()
        ReflectionHelpers.setField(activity,"ui",AccessUi(activity))
        ReflectionHelpers.callInstanceMethod<Unit>(activity,"createAccess")
        return activity
    }
    @Test fun companySelectionIsOnlyAfterCreatingCredentialsAndBothPasswordFieldsStartMasked() {
        val activity=screen();val nodes=views(activity.window.decorView)
        assertTrue(nodes.filterIsInstance<Spinner>().isEmpty())
        assertFalse(nodes.filterIsInstance<TextView>().any {it.text.toString() in listOf("Santo Inácio","Cafeara","Santa Inês")})
        val fields=nodes.filterIsInstance<EditText>()
        assertEquals(4,fields.size)
        assertEquals(2,fields.count {it.transformationMethod is PasswordTransformationMethod})
    }
    @Test fun mismatchingPasswordsAreRejectedBeforeAnyFirebaseAccountOrProfileIsCreated() {
        val activity=screen();val nodes=views(activity.window.decorView)
        val fields=nodes.filterIsInstance<EditText>()
        fields[0].setText("00123");fields[1].setText("Pessoa fictícia");fields[2].setText("example-first");fields[3].setText("example-other")
        nodes.filterIsInstance<TextView>().single {it.text=="Continuar"}.performClick()
        val labels=views(ShadowAlertDialog.getLatestAlertDialog().window!!.decorView).filterIsInstance<TextView>().map {it.text.toString()}
        assertTrue(labels.any {it.contains("senhas iguais")})
    }
}
