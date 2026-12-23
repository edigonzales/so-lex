// M1 only. Run against an empty pair of schemas in a disposable database.
parameter('dbSchema', required: true, description: 'Fresh schema name starting with m1_')
parameter('transfer', type: 'path', required: true, description: 'Destination for the complete XTF')

def checked = { name ->
    if (!(name ==~ /m1_[a-z0-9_]{1,40}/)) throw new IllegalArgumentException('Invalid M1 schema')
    name
}
def model = 'SO_AGI_Legal_20261222'
def inputs = ['kuerzelregister': 'kuerzelregister', 'bgs-999-99': 'bgs',
              'rrb-2024-9001': 'rrb-1', 'rrb-2024-9002': 'rrb-2']
def checks = []
(inputs.values().toList() + ['links', 'bgs-corrected']).each { entry ->
    def check = "check-${entry}".toString()
    checks.add(check)
    task(check, IliValidator) {
        dataFile = file("testdata/${entry}.xtf")
        modelDirectory = file('../model')
    }
}

def sql = { name, deps, paths, args = [:] ->
    task(name, SqlExecutor, dependsOn: deps) {
        database = 'm1'
        scripts = paths.collect { file("sql/${it}.sql") }
        sqlParameters = [dbSchema: checked(parameter('dbSchema'))] + args
    }
}
sql('preflight', checks, ['checks/fresh'])

def setup = { name, previous, suffix ->
    def create = name + 'Tables'
    task(create, Ili2pgImportSchema, dependsOn: previous) {
        database = 'm1'
        schema = checked(parameter('dbSchema')) + suffix
        modelNames = [model]
        modelDirectories = [file('../model')]
        createBasketCol = true
        createTidCol = true
        createFk = true
        createUnique = true
        createImportTabs = true
    }
    task(name, SqlExecutor, dependsOn: create) {
        database = 'm1'
        scripts = [file('sql/role-keys.sql')]
        sqlParameters = [schemaName: checked(parameter('dbSchema')) + suffix]
    }
}
setup('setup', 'preflight', '')
task('initLinks', Ili2pgImport, dependsOn: 'setup') {
    database = 'm1'
    schema = checked(parameter('dbSchema'))
    modelNames = [model]
    modelDirectories = [file('../model')]
    dataFiles = [file('testdata/links.xtf')]
    datasetNames = ['links']
    importTid = true
    importBid = true
}
def replace = { name, previous, selection ->
    task(name, Ili2pgReplace, dependsOn: previous) {
        database = 'm1'
        schema = checked(parameter('dbSchema'))
        modelNames = [model]
        modelDirectories = [file('../model')]
        dataFiles = selection.values().collect { file("testdata/${it}.xtf") }
        datasetNames = selection.keySet().toList()
        importTid = true
        importBid = true
    }
}
replace('load', 'initLinks', inputs)
def linkChecks = ['link/resolve', 'checks/evidence', 'checks/targets']
sql('baseline', 'load', ['checks/baseline', 'checks/duplicates'] + linkChecks, [days: 'drei'])
sql('clear', 'baseline', ['link/clear'])
replace('correct', 'clear', ['bgs-999-99': 'bgs-corrected'])
sql('relink', 'correct', linkChecks + ['checks/save'], [days: 'zehn'])
sql('clearAgain', 'relink', ['link/clear'])
replace('repeatReplace', 'clearAgain', ['bgs-999-99': 'bgs-corrected'])
sql('repeatLink', 'repeatReplace', linkChecks, [days: 'zehn'])

task('validate', Ili2pgValidate, dependsOn: 'repeatLink') {
    database = 'm1'
    schema = checked(parameter('dbSchema'))
    modelNames = [model]
    modelDirectories = [file('../model')]
    exportTid = true
}
task('exportAll', Ili2pgExport, dependsOn: 'validate') {
    database = 'm1'
    schema = checked(parameter('dbSchema'))
    modelNames = [model]
    modelDirectories = [file('../model')]
    dataFiles = [parameter('transfer')]
    exportTid = true
}
task('validateTransfer', IliValidator, dependsOn: 'exportAll') {
    dataFile = parameter('transfer')
    modelDirectory = file('../model')
}
setup('setupCopy', 'validateTransfer', '_copy')
task('readBack', Ili2pgImport, dependsOn: 'setupCopy') {
    database = 'm1'
    schema = checked(parameter('dbSchema')) + '_copy'
    modelNames = [model]
    modelDirectories = [file('../model')]
    dataFiles = [parameter('transfer')]
    importTid = true
    importBid = true
}
sql('compare', 'readBack', ['checks/compare'])
defaults 'compare'
