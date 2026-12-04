"""Disable macros and document-link updates in the pinned LibreOfficeKit loader."""

from pathlib import Path
import sys

engine = Path(sys.argv[1]) / "desktop/source/lib/init.cxx"
source = engine.read_text(encoding="utf-8")
marker = "// PenaRingan: offline converter never executes document macros."
if marker in source:
    sys.exit(0)

macro_header = "#include <com/sun/star/document/MacroExecMode.hpp>"
update_header = "#include <com/sun/star/document/UpdateDocMode.hpp>"
if update_header not in source:
    if source.count(macro_header) != 1:
        raise ValueError("Unexpected upstream macro header")
    source = source.replace(macro_header, f"{macro_header}\n{update_header}")

macro_start = "#if defined(ANDROID) && HAVE_FEATURE_ANDROID_LOK\n        sal_Int16 nMacroExecMode"
begin = source.index(macro_start)
end = source.index("#endif", begin) + len("#endif")
if "EnableMacrosExecution" not in source[begin:end]:
    raise ValueError("Unexpected upstream macro switch")
locked = """        // PenaRingan: offline converter never executes document macros.
        constexpr sal_Int16 nMacroExecMode = document::MacroExecMode::NEVER_EXECUTE;
        auto macroConfig = comphelper::ConfigurationChanges::create();
        officecfg::Office::Common::Security::Scripting::DisableMacrosExecution::set(true, macroConfig);
        macroConfig->commit();"""
source = source[:begin] + locked + source[end:]

key = 'comphelper::makePropertyValue(u"MacroExecutionMode"_ustr, nMacroExecMode),'
if source.count(key) != 1:
    raise ValueError("Unexpected upstream macro property")
source = source.replace(
    key,
    key + '\n            comphelper::makePropertyValue(u"UpdateDocMode"_ustr, document::UpdateDocMode::NO_UPDATE),',
)
engine.write_text(source, encoding="utf-8")
