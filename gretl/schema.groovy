// Local bootstrap for a fresh schema. Production DDL is managed separately.
parameter('dbSchema', defaultValue: 'solex', description: 'New SO-LEX schema')
def model = 'SO_AGI_Legal_20261222'

task('checkSchema', SqlExecutor) {
    def name = parameter('dbSchema')
    if (!(name ==~ /[a-z_][a-z0-9_]{0,62}/) || name.startsWith('pg_'))
        throw new IllegalArgumentException('Invalid schema name')
    database = 'solex'
    scripts = [file('sql/check_schema.sql')]
    sqlParameters = [dbSchema: name]
}

task('createSchema', Ili2pgImportSchema, dependsOn: 'checkSchema') {
    database = 'solex'
    schema = parameter('dbSchema')
    modelNames = [model]
    modelDirectories = [file('../model')]
    createBasketCol = true
    createTidCol = true
    createFk = true
    createFkIdx = true
    createEnumTabs = true
    createDatasetCol = true
    createUnique = true
    createImportTabs = true
}

task('decisionLookup', SqlExecutor, dependsOn: 'createSchema') {
    database = 'solex'
    scripts = [file('sql/create_views.sql')]
    sqlParameters = [dbSchema: parameter('dbSchema')]
}

task('initLinks', Ili2pgImport, dependsOn: 'decisionLookup') {
    database = 'solex'
    schema = parameter('dbSchema')
    modelNames = [model]
    modelDirectories = [file('../model')]
    dataFiles = [file('links.xtf')]
    datasetNames = ['links']
    importTid = true
    importBid = true
}

defaults 'initLinks'
