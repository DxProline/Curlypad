// Curlypad: compiles one C# or Visual Basic program with Roslyn and runs it here, in the .NET of the WebView.
using System.IO.Compression;
using System.Reflection;
using System.Runtime.InteropServices.JavaScript;
using System.Text;
using Microsoft.CodeAnalysis;
using Microsoft.CodeAnalysis.CSharp;
using Microsoft.CodeAnalysis.Emit;
using Microsoft.CodeAnalysis.Text;
using Microsoft.CodeAnalysis.VisualBasic;

public static partial class Runner
{
    [JSImport("globalThis.curlypadPut")] internal static partial void Put(int kind, string text);

    sealed class Writer(int kind) : TextWriter
    {
        readonly StringBuilder held = new();
        public override Encoding Encoding => Encoding.UTF8;
        public override void Write(char value) { held.Append(value); if (value == '\n' || held.Length > 4000) Flush(); }
        public override void Write(string? value) { if (value is null) return; held.Append(value); if (held.Length > 4000 || value.Contains('\n')) Flush(); }
        public override void Write(char[] buffer, int index, int count) => Write(new string(buffer, index, count));
        public override void Flush() { if (held.Length > 0) { Put(kind, held.ToString()); held.Clear(); } }
    }

    static List<MetadataReference> References(byte[] zip)
    {
        var list = new List<MetadataReference>();
        using var archive = new ZipArchive(new MemoryStream(zip));
        foreach (var entry in archive.Entries)
        {
            using var stream = entry.Open(); using var copy = new MemoryStream(); stream.CopyTo(copy);
            list.Add(MetadataReference.CreateFromImage(copy.ToArray()));
        }
        return list;
    }

    [JSExport]
    internal static async Task<int> Run(string code, string language, string input, byte[] references)
    {
        var output = new Writer(0); var errors = new Writer(1);
        Console.SetOut(output); Console.SetError(errors); Console.SetIn(new StringReader(input));
        var refs = References(references); AppDomain.CurrentDomain.ProcessExit += (_, _) => { output.Flush(); errors.Flush(); };
        Compilation compilation; var text = SourceText.From(code, Encoding.UTF8);
        if (language == "vb")
        {
            var tree = VisualBasicSyntaxTree.ParseText(text, new VisualBasicParseOptions(Microsoft.CodeAnalysis.VisualBasic.LanguageVersion.Latest), "main.vb");
            compilation = VisualBasicCompilation.Create("main", [tree], refs, new VisualBasicCompilationOptions(OutputKind.ConsoleApplication, optionInfer: true, optimizationLevel: OptimizationLevel.Debug, concurrentBuild: false,
                globalImports: GlobalImport.Parse("System", "System.Collections.Generic", "System.IO", "System.Linq", "System.Threading.Tasks", "Microsoft.VisualBasic")));
        }
        else
        {
            var options = new CSharpParseOptions(Microsoft.CodeAnalysis.CSharp.LanguageVersion.Latest);
            // The same usings that a new console project has.
            var usings = CSharpSyntaxTree.ParseText(string.Concat(new[] { "System", "System.Collections.Generic", "System.IO", "System.Linq", "System.Threading", "System.Threading.Tasks" }.Select(n => $"global using global::{n};\n")), options, "usings.cs", Encoding.UTF8);
            compilation = CSharpCompilation.Create("main", [CSharpSyntaxTree.ParseText(text, options, "main.cs"), usings], refs, new CSharpCompilationOptions(OutputKind.ConsoleApplication, allowUnsafe: true, concurrentBuild: false,
                optimizationLevel: OptimizationLevel.Debug, nullableContextOptions: NullableContextOptions.Disable));
        }
        using var pe = new MemoryStream(); using var pdb = new MemoryStream();
        // Inside Task.Run a wait for another task can run that task itself. Elsewhere this single thread can't wait, and Roslyn (and many programs) do.
        var made = await Task.Run(() => compilation.Emit(pe, pdb, options: new EmitOptions(debugInformationFormat: DebugInformationFormat.PortablePdb)));
        foreach (var one in made.Diagnostics.Where(d => d.Severity == DiagnosticSeverity.Error || (d.Severity == DiagnosticSeverity.Warning && d.Id.StartsWith("CS0"))).OrderBy(d => d.Location.SourceSpan.Start))
        {
            var at = one.Location.GetLineSpan();
            Put(1, $"{(one.Location.IsInSource ? $"{at.Path}:{at.StartLinePosition.Line + 1}:{at.StartLinePosition.Character + 1}: " : "")}{one.Severity.ToString().ToLowerInvariant()} {one.Id}: {one.GetMessage()}\n");
        }
        if (!made.Success) return 1;
        var symbol = compilation.GetEntryPoint(default)!;
        var assembly = Assembly.Load(pe.ToArray(), pdb.ToArray());
        // A thread can't wait here, so an async Main runs directly and not through the waiting helper of the compiler.
        const BindingFlags any = BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic;
        var main = symbol.ReturnType.Name == "Task" ? assembly.GetType(Name(symbol.ContainingType))!.GetMethods(any).First(m => m.Name == symbol.MetadataName) : assembly.EntryPoint!;
        Put(2, "");
        var status = 0;
        try
        {
            var result = await Task.Run(object? () => main.Invoke(null, main.GetParameters().Length == 0 ? null : [Array.Empty<string>()]));
            if (result is Task task) { await task; result = task.GetType().GetProperty("Result")?.GetValue(task); }
            status = result is int number ? number : Environment.ExitCode;
        }
        catch (Exception e)
        {
            var real = e is TargetInvocationException { InnerException: { } inside } ? inside : e;
            output.Flush(); errors.Flush();
            var lines = real.ToString().Split('\n').Where(l => !l.Contains("System.Reflection.") && !l.Contains("Runner.Run(") && !l.Contains("InvokeStub_") && !l.Contains("Runner.<Run>"));
            Put(1, "Unhandled exception. " + string.Join('\n', lines).TrimEnd() + "\n");
            return 1;
        }
        output.Flush(); errors.Flush();
        if (status != 0) Put(1, $"Exit code {status}\n");
        return status;
    }

    static string Name(INamedTypeSymbol type) => type.ContainingType is { } outer ? Name(outer) + "+" + type.MetadataName : (type.ContainingNamespace.IsGlobalNamespace ? "" : type.ContainingNamespace.ToDisplayString() + ".") + type.MetadataName;

    static void Main() { }
}
