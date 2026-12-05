subdir('src')

res = structured_sources(
	[],
	{'META-INF/services/': 'res/com.sun.source.util.Plugin'}
)

javac_annotation_typecheck = jar('javac_annotation_typecheck', sources: srcs, java_resources: res)
