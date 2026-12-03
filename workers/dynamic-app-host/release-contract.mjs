export const requiredSecrets=['LIFESPACE_APPLICATION_CREDENTIAL','LIFESPACE_IDENTITY_BASE_URL','LIFESPACE_CORE_BASE_URL','APP_OWNER_USER_ID','APP_PUBLISH_KEY'];
export function assertConfig(c){
 const expectedBindings=[{name:'RUNNERS',class_name:'AppRunner'},{name:'INSTANCES',class_name:'AppInstance'}];
 if(c.name!=='aloha-dynamic-app-host'||c.main!=='worker.mjs'||c.workers_dev!==false||c.preview_urls!==false||c.keep_vars!==true||c.route||c.routes||c.vars||c.env||c.previews||c.assets||c.services?.length!==1||c.services[0].binding!=='ALOHA_WORKSPACE'||c.services[0].service!=='aloha-app-settings'||c.services[0].entrypoint!=='WorkspaceReader'||'worker_loaders' in c||JSON.stringify(c.durable_objects?.bindings)!==JSON.stringify(expectedBindings)||JSON.stringify(c.migrations)!==JSON.stringify([{tag:'v1',new_sqlite_classes:['AppRunner','AppInstance']}]))throw Error('Unsafe ordinary Host configuration');
}
