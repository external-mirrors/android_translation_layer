// SPDX-License-Identifier: GPL-3.0-only
// © Mis012 2025

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import gnu.getopt.Getopt;
import gnu.getopt.LongOpt;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.TypeReference;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.ParameterNode;
import org.objectweb.asm.tree.TypeAnnotationNode;

public class JNIHeaderGenerator {
	private static PrintStream out = System.out;
	private static boolean short_defines = false;
	private static ArrayList<JarFile> classpath = new ArrayList<JarFile>();
	private static String customIfdefGuard = null;

	private static void printUsage() {
		System.err.println(
				"Usage: java -cp ... JNIHeaderGenerator [-s] [-h <header-guard>] [-d <destdir>] --jar-file <path-to-jar> <fully.qualified.ClassName> [<fully.qualified.ClassName> ...]");
	}

	private static void printHelp() {
		printUsage();
		System.err.printf("\n"
				+ "This program generates header files akin to java -h, but it operates on jar files.\n"
				+ "It also has some functionality to customize the output.\n"
				+ "\n"
				+ "The following options are accepted:\n"
				+ "-h --help            display this help\n"
				+ "-j --jar-file        the jar file to process\n"
				+ "-s --short-defines   instead of javah-like behavior, generate defines\n"
				+ "                      as <unqualified-class-name>_<field-name>, and fail\n"
				+ "                      if there are multiple classes with the same name\n"
				+ "-g --header-guard    instead of javah-like behavior, use this include guard for the header\n"
				+ "-c --classpath <cp>    all dependencies needed to correctly assign jstring/jclass/jthrowable\n"
				+ "-d <destdir>          output directory to place generated header files in\n");
	}

	public static void main(String[] argv) throws IOException {

		LongOpt[] longopts = new LongOpt[] {
				new LongOpt("help", LongOpt.NO_ARGUMENT, null, 'h'),
				new LongOpt("jar-file", LongOpt.REQUIRED_ARGUMENT, null, 'j'),
				new LongOpt("classpath", LongOpt.REQUIRED_ARGUMENT, null, 'c'),
				new LongOpt("short-defines", LongOpt.NO_ARGUMENT, null, 's'),
				new LongOpt("header-guard", LongOpt.REQUIRED_ARGUMENT, null, 'g'),
		};

		Getopt g = new Getopt("JNIHeaderGenerator", argv, "hd:j:c:sg:", longopts);

		String destDir = null;
		String jarPath = null;
		String rawClasspath = null;

		int c;
		while ((c = g.getopt()) != -1) {
			switch (c) {
				case 'h':
					printHelp();
					System.exit(1);
					break;
				case 'd':
					destDir = g.getOptarg();
					break;
				case 'j':
					jarPath = g.getOptarg();
					break;
				case 'c':
					rawClasspath = g.getOptarg();
					break;
				case 's':
					short_defines = true;
					break;
				case 'g':
					customIfdefGuard = g.getOptarg();
					break;
				case '?':
					printUsage();
					System.exit(1);
					break;
			}
		}

		if (jarPath == null) {
			System.err.println("error: no jar file specified");
			printUsage();
			System.exit(1);
		}

		if (destDir == null) {
			System.err.println("error: no output directory specified");
			printUsage();
			System.exit(1);
		}

		classpath.add(new JarFile(jarPath));
		if (rawClasspath != null) {
			for (String classpathEntry : rawClasspath.split(":"))
				classpath.add(new JarFile(classpathEntry));
		}

		ArrayList<String> classes = new ArrayList<String>();
		for (int i = g.getOptind(); i < argv.length; i++) {
			classes.add(argv[i]);
		}

		if (classes.size() == 0) {
			System.err.println("error: no class name(s) specified");
			printUsage();
			System.exit(1);
		}

		if (short_defines) {
			HashSet<String> seenClasses = new HashSet<>();
			for (String qualified_class : classes) {
				String unqualified_class = qualified_class
						.substring(qualified_class.lastIndexOf(".") + 1);
				if (!seenClasses.add(unqualified_class)) {
					System.err.println(
							"error: --short-defines specified but conflicting class names were provided");
					printUsage();
					System.exit(1);
				}
			}
		}

		TreeMap<String, TreeMap<String, String>> filesToOutput = new TreeMap<>();
		for (String className : classes) {
			/*
			 * ensure consistent ordering by using a TreeMap with the class name as the key
			 */
			TreeMap<String, String> generatedSections = new TreeMap<>();
			filesToOutput.put(className, generatedSections);
		}

		JarFile jar = new JarFile(jarPath);

		for (Enumeration<JarEntry> e = jar.entries(); e.hasMoreElements();) {
			JarEntry entry = e.nextElement();
			for (String className : classes) {
				String entryName = className.replace('.', '/');
				boolean main;
				if ((main = entry.getName().equals(entryName + ".class"))
						|| entry.getName().startsWith(entryName + "$")) {
					String generatedSection = processClassFile(jar, entry);
					/*
					 * sort the toplevel class first, then lexicographic sorting for the inner
					 * classes
					 */
					if (generatedSection != null) {
						Map<String, String> generatedSections = filesToOutput.get(className);
						generatedSections.put((main ? "!" : "") + entry.getName(),
								generatedSection);
					}
				}
			}
		}

		for (Map.Entry<String, TreeMap<String, String>> entry : filesToOutput.entrySet()) {
			String fileName = entry.getKey().replaceAll("[.$]", "_") + ".h";

			/* write to a temp file and only commit if the contents differ (ninja uses mtime) */
			Path tempPath = Files.createTempFile("jni_header_gen__" + fileName, null);

			out = new PrintStream(tempPath.toString());
			out.print("/* DO NOT EDIT THIS FILE - it is machine generated */\n" +
			          "#include <jni.h>\n");
			for (String generatedSection : entry.getValue().values()) {
				out.print("\n" + generatedSection);
			}
			out.close();

			String destPath = destDir + "/" + fileName;
			Path _destPath = Path.of(destPath);
			if (Files.notExists(_destPath) || Files.mismatch(tempPath, _destPath) != -1)
				Files.move(tempPath, _destPath, StandardCopyOption.REPLACE_EXISTING);
			else
				Files.delete(tempPath);

		}
	}

	private static String processClassFile(JarFile jar, JarEntry entry) throws IOException {
		String className = entry.getName().substring(0, entry.getName().lastIndexOf(".class")).replace('/',
				'.');

		String sanitizedClassName = short_defines
				? className.substring(className.lastIndexOf(".") + 1).replace('$', '_')
				: className.replace('.', '_').replace('$', '_');
		String entryName = className.replace('.', '/');
		String ifdefGuard = (customIfdefGuard != null) ? customIfdefGuard : ("_Included_" + sanitizedClassName);

		StringBuilder builder = new StringBuilder(128);

		builder.append("#ifndef " + ifdefGuard + "\n" +
				"#define " + ifdefGuard + "\n" +
				"#ifdef __cplusplus\n" +
				"extern \"C\" {\n" +
				"#endif\n");

		ClassNode classNode;
		try (InputStream in = jar.getInputStream(entry)) {
			classNode = new ClassNode();
			new ClassReader(in).accept(classNode, ClassReader.SKIP_CODE);
		}

		boolean haveStatics = false;
		for (FieldNode f : classNode.fields) {
			if ((f.access & Opcodes.ACC_STATIC) != 0
					&& (f.access & Opcodes.ACC_FINAL) != 0
					&& f.value != null) {
				haveStatics = true;
				printStaticFinal(builder, className, f.name, f.desc, f.value);
			}
		}

		HashMap<String, Integer> overloadCounts = new HashMap<>();
		for (MethodNode m : classNode.methods) {
			if ((m.access & Opcodes.ACC_NATIVE) != 0) {
				overloadCounts.merge(m.name, 1, Integer::sum);
			}
		}

		for (MethodNode m : classNode.methods) {
			if ((m.access & Opcodes.ACC_NATIVE) != 0) {
				printPrototype(builder, className, m.access, m.name, m.desc, m.parameters,
				               m.invisibleTypeAnnotations, overloadCounts.get(m.name) > 1);
			}
		}

		builder.append("#ifdef __cplusplus\n" +
				"}\n" +
				"#endif\n" +
				"#endif\n");

		if (haveStatics || overloadCounts.size() > 0)
			return new String(builder);
		else
			return null;
	}

	private static void printPrototype(StringBuilder builder, String className, int access, String name,
			String descriptor, List<ParameterNode> args, List<TypeAnnotationNode> invisibleTypeAnnotations, boolean needsDisambiguation) {
		String mangledName = String.format("Java_%s_%s", jniMangle(className), jniMangle(name));
		if (needsDisambiguation) {
			String paramsDesc = descriptor.substring(descriptor.indexOf("(") + 1,
					descriptor.indexOf(")"));
			mangledName += "__" + jniMangle(paramsDesc);
		}

		Type returnType = Type.getReturnType(descriptor);
		Type[] argTypes = Type.getArgumentTypes(descriptor);
		int numArgs = argTypes.length;

		/* process pointer annotations */
		String returnPointerType = null;
		String[] pointerTypes = new String[numArgs]; /* guaranteed null initalized */

		if (invisibleTypeAnnotations != null) {
			for (TypeAnnotationNode annotation : invisibleTypeAnnotations) {
				if (annotation.desc.equals("Landroid/atl/annotation/p;")) {
					String pointerType;
					if (annotation.values != null && annotation.values.size() == 2 && annotation.values.get(0).equals("value"))
						pointerType = (String)annotation.values.get(1);
					else
						throw new AssertionError("invalid p annotation while processing method " + className + "." + name + " (annotation.values: " + annotation.values + ")");

					TypeReference ref = new TypeReference(annotation.typeRef);
					switch (ref.getSort()) {
						case TypeReference.METHOD_RETURN:
							if (returnType.getSort() != Type.LONG)
								throw new AssertionError("invalid p annotation while processing method " + className + "." + name + " (type must be long, was: " + returnType + ")");
							returnPointerType = pointerType;
							break;
						case TypeReference.METHOD_FORMAL_PARAMETER:
							int paramIndex = ref.getFormalParameterIndex();
							if (argTypes[paramIndex].getSort() != Type.LONG)
								throw new AssertionError("invalid p annotation while processing method " + className + "." + name + " (type must be long, was: " + argTypes[paramIndex] + ")");
							pointerTypes[paramIndex] = pointerType;
							break;
					}
				}
			}
		}

		String retType = (returnPointerType == null) ? toJniType(returnType) : returnPointerType;

		StringBuilder params = new StringBuilder("JNIEnv *env");
		params.append(((access & Opcodes.ACC_STATIC) != 0) ? ", jclass this" : ", jobject this");
		if (argTypes.length > 0) {
			/* null args means the jar was compiled without `-parameters` */
			assert (args == null || argTypes.length == args.size());
			for (int i = 0; i < argTypes.length; i++) {
				String argType = (pointerTypes[i] == null) ? toJniType(argTypes[i]) : pointerTypes[i];
				String argName = (args != null) ? args.get(i).name : "_arg" + i;
				params.append(String.format(", %s %s", argType, argName));
			}
		}
		builder.append(String.format("JNIEXPORT %s JNICALL %s(%s);\n",
				retType, mangledName, new String(params)));
	}

	private static void printStaticFinal(StringBuilder builder, String className, String name, String descriptor,
			Object value) {
		String sanitizedClassName = short_defines
				? className.substring(className.lastIndexOf(".") + 1).replace('$', '_')
				: className.replace('.', '_').replace('$', '_');
		switch (descriptor) {
			case "Z":
				value = ((int) value != 0 ? "1L" : "0L");
				break;
			case "B":
			case "S":
			case "I":
				value += "L";
				break;
			case "J":
				value += "LL";
				break;
			case "F":
				float fv = ((Float) value).floatValue();
				value = (Float.isInfinite(fv))
						? ((fv < 0) ? "-" : "") + "Inff"
						: value.toString() + "f";
				break;
			case "D":
				double d = ((Double) value).doubleValue();
				value = (Double.isInfinite(d))
						? ((d < 0) ? "-" : "") + "InfD"
						: value.toString();
				break;
			case "C":
				value = String.valueOf(((int) value) & 0xffff) + "L";
				break;
			default:
				value = null;
				break;
		}

		if (value != null)
			builder.append(String.format("#define %s_%s %s\n", sanitizedClassName, name, value));
	}

	/* helpers */
	private static String jniMangle(String orig) {
		StringBuilder mangled = new StringBuilder();
		for (int i = 0; i < orig.length(); i++) {
			char c = orig.charAt(i);
			switch (c) {
				case '/':
				case '.':
					mangled.append("_");
					break;
				case '_':
					mangled.append("_1");
					break;
				case ';':
					mangled.append("_2");
					break;
				case '[':
					mangled.append("_3");
					break;
				default:
					if (c <= 0x7f &&
							((c >= 'A' && c <= 'Z')
									|| (c >= 'a' && c <= 'z')
									|| (c >= '0' && c <= '9')))
						mangled.append(c);
					else
						mangled.append(String.format("_%05x", (int) c));
					break;
			}
		}

		return new String(mangled);
	}

	private static String toJniType(Type t) {
		switch (t.getSort()) {
			case Type.ARRAY: {
				Type e = t.getElementType();
				switch (e.getSort()) {
					case Type.VOID:
						throw new AssertionError("[V encountered in toJniType");
					case Type.BOOLEAN:
						return "jbooleanArray";
					case Type.BYTE:
						return "jbyteArray";
					case Type.CHAR:
						return "jcharArray";
					case Type.SHORT:
						return "jshortArray";
					case Type.INT:
						return "jintArray";
					case Type.LONG:
						return "jlongArray";
					case Type.FLOAT:
						return "jfloatArray";
					case Type.DOUBLE:
						return "jdoubleArray";
					case Type.ARRAY: /* fallthrough */
					case Type.OBJECT:
						return "jobjectArray";
				}
			}

			case Type.VOID:
				return "void";
			case Type.BOOLEAN:
				return "jboolean";
			case Type.BYTE:
				return "jbyte";
			case Type.CHAR:
				return "jchar";
			case Type.SHORT:
				return "jshort";
			case Type.INT:
				return "jint";
			case Type.LONG:
				return "jlong";
			case Type.FLOAT:
				return "jfloat";
			case Type.DOUBLE:
				return "jdouble";
			case Type.OBJECT:
				String className = t.getClassName();
				/* String is final */
				if (className.equals("java.lang.String")) {
					return "jstring";
					/* so is Class */
				} else if (className.equals("java.lang.Class")) {
					return "jclass";
				} else if (isSubtypeOf(className, "java.lang.Throwable")) {
					return "jthrowable";
				} else {
					return "jobject";
				}
		}

		/* should be unreachable */
		return null;
	}

	static boolean isSubtypeOf(String className, String ancestor) {
		/*
		 * ancestor is always an internal class, so at some point in the hierarchy
		 * we're bound to get to classes that we can instantiate
		 */
		try {
			Class<?> cls = Class.forName(className.replace('$', '.'), false,
					JNIHeaderGenerator.class.getClassLoader());
			Class<?> anc = Class.forName(ancestor, false, JNIHeaderGenerator.class.getClassLoader());
			return anc.isAssignableFrom(cls);
		} catch (ClassNotFoundException | NoClassDefFoundError e) {
		}

		/*
		 * for classes that are not part of the stdlib, we allow passing a classpath of
		 * jars
		 * the first entry is implicitly the jar file that we are generating headers for
		 */
		for (JarFile jar : classpath) {
			try {
				String entryName = className.replace('.', '/');
				JarEntry entry = jar.getJarEntry(entryName + ".class");
				if (entry != null) {
					try (InputStream in = jar.getInputStream(entry)) {
						ClassNode node = new ClassNode();
						new ClassReader(in).accept(node, ClassReader.SKIP_CODE);

						// climb up the ancestry tree
						if (node.superName != null) {
							return isSubtypeOf(node.superName, ancestor);
						}
						return false;
					}
				}
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
		return false;
	}
}
