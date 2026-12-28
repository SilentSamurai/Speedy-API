package com.github.silent.samurai.speedy.engine;

import com.github.silent.samurai.speedy.backend.DefaultQueryProcessor;
import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.conversion.codec.ConversionContext;
import com.github.silent.samurai.speedy.dialects.SpeedyDialect;
import com.github.silent.samurai.speedy.enums.BulkOperation;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.enums.SpeedyRequestType;
import com.github.silent.samurai.speedy.events.EventProcessor;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.handlers.*;
import com.github.silent.samurai.speedy.interfaces.Handler;
import com.github.silent.samurai.speedy.interfaces.ISpeedyConfiguration;
import com.github.silent.samurai.speedy.interfaces.backend.QueryProcessor;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import com.github.silent.samurai.speedy.interfaces.request.IRequestBodyParser;
import com.github.silent.samurai.speedy.interfaces.request.SpeedyBody;
import com.github.silent.samurai.speedy.interfaces.response.IResponseSerializerV2;
import com.github.silent.samurai.speedy.interfaces.response.SpeedyResponse;
import com.github.silent.samurai.speedy.models.SpeedyHeaders;
import com.github.silent.samurai.speedy.parser.SpeedyUriContext;
import com.github.silent.samurai.speedy.policy.PolicyBuilder;
import com.github.silent.samurai.speedy.policy.PolicyEngine;
import com.github.silent.samurai.speedy.policy.SpeedyAuthContext;
import com.github.silent.samurai.speedy.validation.ValidationProcessor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import javax.sql.DataSource;
import java.util.List;

public class DefaultSpeedyEngine implements SpeedyEngine {

    private static final int MAX_QUERY_PROCESSOR_CACHE_SIZE = 100;
    private final ISpeedyConfiguration config;
    private final SpeedyDialect dialect;
    private final MetaModel metaModel;
    private final EventProcessor eventProcessor;
    private final ValidationProcessor validationProcessor;
    private final ConversionContext conversionContext;
    private final List<Handler> uriChain;
    private final List<Handler> headerChain;
    private final List<Handler> operationChain;
    private final List<Handler> queryBodyChain;
    private final List<Handler> aggregateBodyChain;
    private final List<Handler> createBodyChain;
    private final List<Handler> updateBodyChain;
    private final List<Handler> deleteBodyChain;
    private final List<Handler> parserSelectionChain;
    private final List<Handler> serializerSelectionChain;
    private final List<Handler> getChain;
    private final List<Handler> queryChain;
    private final List<Handler> aggregateChain;
    private final List<Handler> createChain;
    private final List<Handler> updateChain;
    private final List<Handler> replaceChain;
    private final List<Handler> deleteChain;
    private final List<Handler> metadataChain;
    private final java.util.Map<DataSource, QueryProcessor> queryProcessorCache =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<DataSource, QueryProcessor> eldest) {
                    return size() > MAX_QUERY_PROCESSOR_CACHE_SIZE;
                }
            });

    public DefaultSpeedyEngine(ISpeedyConfiguration config,
                               SpeedyDialect dialect,
                               MetaModel metaModel,
                               EventProcessor eventProcessor,
                               ValidationProcessor validationProcessor,
                               long maxRequestBodySize,
                               ConversionContext conversionContext,
                               ContentNegotiationManager negotiationManager) {
        this.config = config;
        this.dialect = dialect;
        this.metaModel = metaModel;
        this.eventProcessor = eventProcessor;
        this.validationProcessor = validationProcessor;
        this.conversionContext = conversionContext;

        uriChain = List.of(
                new HeadHandler(),
                new UriParserHandler(),
                new TailHandler()
        );

        headerChain = List.of(
                new HeadHandler(),
                new RequestParserHandler(maxRequestBodySize),
                new TailHandler()
        );

        operationChain = List.of(
                new HeadHandler(),
                new OperationResolverHandler(),
                new TailHandler()
        );

        queryBodyChain = List.of(
                new HeadHandler(),
                new QueryBodyParserHandler(),
                new TailHandler()
        );
        aggregateBodyChain = List.of(
                new HeadHandler(),
                new AggregateBodyParserHandler(),
                new TailHandler()
        );
        createBodyChain = List.of(
                new HeadHandler(),
                new CreateBodyParserHandler(),
                new TailHandler()
        );
        updateBodyChain = List.of(
                new HeadHandler(),
                new UpdateBodyParserHandler(),
                new TailHandler()
        );
        deleteBodyChain = List.of(
                new HeadHandler(),
                new DeleteBodyParserHandler(),
                new TailHandler()
        );

        parserSelectionChain = List.of(
                new HeadHandler(),
                new ParserSelectionHandler(negotiationManager),
                new TailHandler()
        );

        serializerSelectionChain = List.of(
                new HeadHandler(),
                new SerializerSelectionHandler(negotiationManager),
                new TailHandler()
        );

        getChain = List.of(
                new HeadHandler(),
                new SpeedyActionCheckHandler(PermissionType.READ),
                new ReadQueryPolicyHandler(),
                new RequestValidationHandler(SpeedyRequestType.GET_LIST),
                new GetHandler(),   
                new ConditionalGetHandler(),
                new ReadFieldFilterHandler(),
                new TailHandler()
        );
        queryChain = List.of(
                new HeadHandler(),
                new SpeedyActionCheckHandler(PermissionType.READ),
                new ReadQueryPolicyHandler(),
                new RequestValidationHandler(SpeedyRequestType.QUERY),
                new QueryHandler(),
                new ReadFieldFilterHandler(),
                new TailHandler()
        );
        aggregateChain = List.of(
                new HeadHandler(),
                new SpeedyActionCheckHandler(PermissionType.READ),
                new AggregatePolicyHandler(),
                new RequestValidationHandler(SpeedyRequestType.AGGREGATE),
                new AggregateHandler(),
                new TailHandler()
        );
        createChain = List.of(
                new HeadHandler(),
                new SpeedyActionCheckHandler(PermissionType.CREATE),
                new CreateRequestPolicyHandler(),
                new IsBulkEnableCheckHandler(BulkOperation.CREATE),
                new AbsentInDbCheckHandler(), // after authorization: the answer discloses which keys exist
                new EtagStampHandler(),
                new CreatePreEventHandler(),
                new RequestValidationHandler(SpeedyRequestType.CREATE),
                new CreateHandler(),
                new WriteEtagHandler(),
                new TailHandler()
        );
        updateChain = List.of(
                new HeadHandler(),
                new SpeedyActionCheckHandler(PermissionType.UPDATE),
                new WriteRequestPolicyHandler(PermissionType.UPDATE),
                new IsBulkEnableCheckHandler(BulkOperation.UPDATE),
                new ExistsInDbCheckHandler(),
                new UpdateAuthorizationPreflight(PermissionType.UPDATE),
                new PreconditionCheckHandler(),
                new EtagStampHandler(),
                new UpdatePreEventHandler(),
                new RequestValidationHandler(SpeedyRequestType.UPDATE),
                new UpdateHandler(),
                new WriteEtagHandler(),
                new ReadFieldFilterHandler(), // the saved row is returned, so it is a read too
                new TailHandler()
        );
        // PUT has its own static and request-policy permission; bulk is independently toggled
        // via BulkOperation.REPLACE.
        replaceChain = List.of(
                new HeadHandler(),
                new SpeedyActionCheckHandler(PermissionType.REPLACE),
                new WriteRequestPolicyHandler(PermissionType.REPLACE),
                new IsBulkEnableCheckHandler(BulkOperation.REPLACE),
                new ExistsInDbCheckHandler(), // all checks need to be performed b4 we touch db
                new UpdateAuthorizationPreflight(PermissionType.REPLACE),
                new PreconditionCheckHandler(),
                new EtagStampHandler(),
                new UpdatePreEventHandler(),
                new RequestValidationHandler(SpeedyRequestType.REPLACE),
                new ReplaceHandler(),
                new WriteEtagHandler(),
                new ReadFieldFilterHandler(), // the saved row is returned, so it is a read too
                new TailHandler()
        );
        deleteChain = List.of(
                new HeadHandler(),
                new SpeedyActionCheckHandler(PermissionType.DELETE),
                new WriteRequestPolicyHandler(PermissionType.DELETE),
                new IsBulkEnableCheckHandler(BulkOperation.DELETE),
                new ExistsInDbCheckHandler(),
                new DeleteRowPolicyPreflightHandler(),
                new PreconditionCheckHandler(),
                new RequestValidationHandler(SpeedyRequestType.DELETE),
                new DeletePreEventHandler(),
                new DeleteHandler(),
                new TailHandler()
        );

        metadataChain = List.of(
                new HeadHandler(),
                new MetadataHandler(),
                new TailHandler()
        );

    }

    @Override
    public SpeedyContext newContext(HttpServletRequest request, HttpServletResponse response) {
        SpeedyContext ctx = new SpeedyContext();
        ctx.put(ISpeedyConfiguration.class, config);
        ctx.put(dialect);
        ctx.put(MetaModel.class, metaModel);
        ctx.put(eventProcessor);
        ctx.put(validationProcessor);
        ctx.put(conversionContext);
        if (request != null) ctx.put(HttpServletRequest.class, request);
        if (response != null) ctx.put(HttpServletResponse.class, response);
        return ctx;
    }

    private void run(List<Handler> chain, SpeedyContext ctx) throws SpeedyHttpException {
        for (Handler handler : chain) {
            handler.process(ctx);
        }
    }

    @Override
    public void prepare(SpeedyContext ctx) throws SpeedyHttpException {
        DataSource dataSource = config.dataSourcePerReq();
        QueryProcessor qp;
        synchronized (queryProcessorCache) {
            qp = queryProcessorCache.get(dataSource);
            if (qp == null) {
                qp = new DefaultQueryProcessor(config.queryBackend(dataSource, dialect));
                queryProcessorCache.put(dataSource, qp);
            }
        }
        ctx.put(QueryProcessor.class, qp);

        SpeedyAuthContext authContext = config.authContextPerReq()
                .orElseGet(() -> PolicyBuilder.denyByDefault().build());
        ctx.put(PolicyEngine.class, new PolicyEngine(authContext));
    }

    @Override
    public SpeedyUriContext parseUri(SpeedyContext ctx) throws SpeedyHttpException {
        run(uriChain, ctx);
        return ctx.get(SpeedyUriContext.class);
    }

    @Override
    public SpeedyHeaders parseHeaders(SpeedyContext ctx) throws SpeedyHttpException {
        run(headerChain, ctx);
        return ctx.get(SpeedyHeaders.class);
    }

    @Override
    public SpeedyRequestType resolveOperation(SpeedyContext ctx) throws SpeedyHttpException {
        run(operationChain, ctx);
        return ctx.get(SpeedyRequestType.class);
    }

    @Override
    public IRequestBodyParser selectBodyParser(SpeedyContext ctx) throws SpeedyHttpException {
        run(parserSelectionChain, ctx);
        return ctx.get(IRequestBodyParser.class);
    }

    @Override
    public SpeedyBody parseQueryBody(SpeedyContext ctx) throws SpeedyHttpException {
        run(queryBodyChain, ctx);
        return ctx.get(SpeedyBody.class);
    }

    @Override
    public SpeedyBody parseAggregateBody(SpeedyContext ctx) throws SpeedyHttpException {
        run(aggregateBodyChain, ctx);
        return ctx.get(SpeedyBody.class);
    }

    @Override
    public SpeedyBody parseCreateBody(SpeedyContext ctx) throws SpeedyHttpException {
        run(createBodyChain, ctx);
        return ctx.get(SpeedyBody.class);
    }

    @Override
    public SpeedyBody parseUpdateBody(SpeedyContext ctx) throws SpeedyHttpException {
        run(updateBodyChain, ctx);
        return ctx.get(SpeedyBody.class);
    }

    @Override
    public SpeedyBody parseDeleteBody(SpeedyContext ctx) throws SpeedyHttpException {
        run(deleteBodyChain, ctx);
        return ctx.get(SpeedyBody.class);
    }

    @Override
    public SpeedyResponse get(SpeedyContext ctx) throws SpeedyHttpException {
        run(getChain, ctx);
        return ctx.get(SpeedyResponse.class);
    }

    @Override
    public SpeedyResponse query(SpeedyContext ctx) throws SpeedyHttpException {
        run(queryChain, ctx);
        return ctx.get(SpeedyResponse.class);
    }

    @Override
    public SpeedyResponse aggregate(SpeedyContext ctx) throws SpeedyHttpException {
        run(aggregateChain, ctx);
        return ctx.get(SpeedyResponse.class);
    }

    @Override
    public SpeedyResponse create(SpeedyContext ctx) throws SpeedyHttpException {
        run(createChain, ctx);
        return ctx.get(SpeedyResponse.class);
    }

    @Override
    public SpeedyResponse update(SpeedyContext ctx) throws SpeedyHttpException {
        run(updateChain, ctx);
        return ctx.get(SpeedyResponse.class);
    }

    @Override
    public SpeedyResponse replace(SpeedyContext ctx) throws SpeedyHttpException {
        run(replaceChain, ctx);
        return ctx.get(SpeedyResponse.class);
    }

    @Override
    public SpeedyResponse delete(SpeedyContext ctx) throws SpeedyHttpException {
        run(deleteChain, ctx);
        return ctx.get(SpeedyResponse.class);
    }

    @Override
    public SpeedyResponse metadata(SpeedyContext ctx) throws SpeedyHttpException {
        run(metadataChain, ctx);
        return ctx.get(SpeedyResponse.class);
    }

    @Override
    public IResponseSerializerV2 selectSerializer(SpeedyContext ctx) throws SpeedyHttpException {
        run(serializerSelectionChain, ctx);
        return ctx.get(IResponseSerializerV2.class);
    }

}
