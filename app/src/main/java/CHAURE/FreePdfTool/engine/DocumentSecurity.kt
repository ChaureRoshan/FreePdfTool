package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument

// What the save dialog needs to warn about before an edited copy is written.
// Digital signatures cover exact byte ranges of the original file, so any
// edit (ours or any other tool's) invalidates them; the warning is truthful
// rather than pretending the signature survives.
data class DocumentSecurity(
    val signatureCount: Int = 0,
    val signatureFieldCount: Int = 0,
    val hasAcroForm: Boolean = false,
    val hasXfaForm: Boolean = false,
    val encrypted: Boolean = false,
    val hasPermissions: Boolean = false,
) {
    val hasSignature: Boolean get() = signatureCount > 0 || signatureFieldCount > 0
    val needsWarning: Boolean get() = hasSignature || hasAcroForm || hasXfaForm || encrypted || hasPermissions

    fun warningLines(): List<String> = buildList {
        if (hasSignature) {
            add(
                "This PDF is digitally signed (${maxOf(signatureCount, signatureFieldCount)} signature" +
                    (if (maxOf(signatureCount, signatureFieldCount) == 1) "" else "s") +
                    "). Editing and saving a copy invalidates the existing signature" +
                    (if (maxOf(signatureCount, signatureFieldCount) == 1) "" else "s") + ".",
            )
        }
        if (hasAcroForm) add("The document contains interactive form fields; edits are written into the page content and form appearance streams are not regenerated.")
        if (hasXfaForm) add("The document contains an XFA form. XFA form data is preserved but not edited or re-rendered.")
        if (encrypted) add("The document was encrypted. Decrypted edits are saved as an unencrypted copy.")
        if (hasPermissions) add("The document declares usage-rights/permission signatures; those permissions do not carry over to the edited copy.")
    }
}

object DocumentSecurityCheck {

    private val ACRO_FORM = COSName.getPDFName("AcroForm")
    private val FIELDS = COSName.getPDFName("Fields")
    private val FT = COSName.getPDFName("FT")
    private val FT_SIG = COSName.getPDFName("Sig")
    private val TYPE = COSName.getPDFName("Type")
    private val TYPE_SIG = COSName.getPDFName("Sig")
    private val BYTE_RANGE = COSName.getPDFName("ByteRange")
    private val PERMS = COSName.getPDFName("Perms")
    private val XFA = COSName.getPDFName("XFA")

    fun inspect(doc: PDDocument): DocumentSecurity {
        val catalog = doc.documentCatalog?.cosObject
        var sigFields = 0
        var sigDicts = 0
        var hasAcro = false
        var hasXfa = false
        var permissions = false
        if (catalog != null) {
            val acro = catalog.getDictionaryObject(ACRO_FORM) as? COSDictionary
            if (acro != null) {
                hasAcro = true
                hasXfa = acro.getDictionaryObject(XFA) != null
                val visited = HashSet<COSDictionary>()
                val fields = acro.getDictionaryObject(FIELDS) as? COSArray
                if (fields != null) {
                    for (i in 0 until fields.size()) {
                        val d = fields.getObject(i) as? COSDictionary ?: continue
                        walkField(d, null, visited) { isSigField, hasSigDict ->
                            if (isSigField) sigFields++
                            if (hasSigDict) sigDicts++
                        }
                    }
                }
            }
            val perms = catalog.getDictionaryObject(PERMS) as? COSDictionary
            if (perms != null) {
                if (perms.getDictionaryObject(COSName.getPDFName("DocMDP")) != null ||
                    perms.getDictionaryObject(COSName.getPDFName("UR3")) != null
                ) {
                    permissions = true
                }
            }
        }
        val encrypted = try {
            doc.isEncrypted || doc.document?.trailer?.getDictionaryObject(COSName.getPDFName("Encrypt")) != null
        } catch (_: Exception) {
            doc.isEncrypted
        }
        return DocumentSecurity(
            signatureCount = sigDicts,
            signatureFieldCount = sigFields,
            hasAcroForm = hasAcro,
            hasXfaForm = hasXfa,
            encrypted = encrypted,
            hasPermissions = permissions,
        )
    }

    private fun walkField(
        node: COSDictionary,
        inheritedFt: COSName?,
        visited: MutableSet<COSDictionary>,
        onLeaf: (isSigField: Boolean, hasSigDict: Boolean) -> Unit,
    ) {
        if (!visited.add(node)) return
        val ft = (node.getDictionaryObject(FT) as? COSName) ?: inheritedFt
        val v = node.getDictionaryObject(COSName.getPDFName("V")) as? COSDictionary
        val vIsSig = v != null && (v.getDictionaryObject(TYPE) == TYPE_SIG ||
            v.getDictionaryObject(BYTE_RANGE) != null ||
            v.getDictionaryObject(COSName.getPDFName("Contents")) != null)
        val hasSigDict = vIsSig || node.getDictionaryObject(TYPE) == TYPE_SIG ||
            (node.getDictionaryObject(BYTE_RANGE) != null && node.getDictionaryObject(COSName.getPDFName("Contents")) != null)
        val kids = node.getDictionaryObject(COSName.getPDFName("Kids")) as? COSArray
        if (kids != null && kids.size() > 0) {
            for (i in 0 until kids.size()) {
                val kid = kids.getObject(i) as? COSDictionary ?: continue
                walkField(kid, ft, visited, onLeaf)
            }
            return
        }
        val isSigField = ft == FT_SIG
        if (isSigField || hasSigDict) onLeaf(isSigField, hasSigDict)
    }
}
